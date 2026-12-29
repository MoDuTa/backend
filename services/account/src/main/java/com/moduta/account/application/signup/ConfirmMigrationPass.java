package com.moduta.account.application.signup;

import com.moduta.account.infra.migration.MigrationPassInbox;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-29 이관 회원 일괄 등록 A2. 고객센터의 PASS·권리 확인 증빙으로 해당 보류 건만 연결한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ConfirmMigrationPass {
    private final JdbcClient jdbc;
    private final Clock clock;
    private final MigrationPassInbox inbox;
    private final TransactionTemplate tx;
    private final MigrationLinks links;
    private final MigrationMatchKeys keys;

    private record Target(String check, String source) {}

    public void execute(String tenant) {
        for (var proof : inbox.proofs(tenant)) {
            try {
                tx.executeWithoutResult(status -> apply(proof));
            } catch (RuntimeException e) {
                // 다른 요청은 계속 처리한다. 예외 메시지에는 증빙과 회원 정보가 포함될 수 있다.
                log.warn(
                        "고객센터 확인 반영 실패. 다음 실행에서 재확인합니다. tenant={} error={}",
                        tenant,
                        e.getClass().getSimpleName());
            }
        }
    }

    private void apply(MigrationPassInbox.Proof proof) {
        var tenant = proof.tenant();
        var request = proof.request();
        var user = proof.user();
        var receipt = proof.receipt();
        var issued = proof.issued();
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,1702))")
                .param(receipt)
                .query()
                .singleRow();
        // 서명한 요청 번호로 저장된 원천을 찾는다. 이미 연결했거나 철회한 건은 복호화하지 않는다.
        var target = jdbc.sql("""
                SELECT r.check_id,r.source_id FROM migration_request r
                JOIN migration_source s USING(tenant_id,source_id)
                WHERE r.tenant_id=? AND r.request_id=? AND r.status='HELD' AND r.hold_reason='PASS_REQUIRED'
                  AND r.account_id IS NULL AND NOT s.is_closed AND s.account_id IS NULL
                FOR UPDATE OF s,r
                """)
                .params(tenant, request)
                .query((r, n) -> new Target(r.getString(1), r.getString(2)))
                .optional();
        if (target.isEmpty()) return;
        var match = target.get();
        if (!keys.alignStored(tenant, match.check(), match.source())) return;

        var locked = jdbc.sql("""
                SELECT r.request_id FROM migration_request r
                JOIN migration_source s USING(tenant_id,source_id)
                JOIN migration_match m USING(tenant_id,source_id,check_id)
                JOIN migration_scope b USING(tenant_id,migration_id)
                JOIN migration_agency g USING(tenant_id,legacy_org_id)
                JOIN tenant_followup f USING(tenant_id)
                JOIN citizen_profile p ON p.account_id=? AND p.phone_key=m.phone_key
                JOIN account a ON a.account_id=p.account_id
                WHERE r.tenant_id=? AND r.request_id=? AND r.check_id=? AND r.source_id=? AND r.status='HELD' AND r.hold_reason='PASS_REQUIRED'
                  AND NOT s.is_closed AND s.account_id IS NULL AND f.ended_at IS NULL AND f.is_ready_confirmed
                  AND a.status='ACTIVE' AND a.role_code='CITIZEN' AND migration_identity_result(p,m)='PASS_REQUIRED'
                  AND date_trunc('second',greatest(r.created_at,p.verified_at,a.joined_at))<=?
                  AND migration_link_allowed(f.service_opened_at,s.retention_years,clock_timestamp())
                  AND (g.retention_until>clock_timestamp() OR (g.retention_until IS NULL AND f.service_opened_at IS NULL))
                  AND NOT EXISTS(SELECT FROM migration_request used WHERE used.pass_receipt_id=?)
                FOR UPDATE OF a,p,s,r FOR SHARE OF f,g
                """)
                .params(user, tenant, request, match.check(), match.source(), Timestamp.from(issued), receipt)
                .query(String.class)
                .optional();
        var now = clock.instant();
        if (locked.isPresent() && !now.isBefore(issued) && now.isBefore(proof.expires()))
            links.complete(tenant, user, List.of(request), now, receipt);
    }
}
