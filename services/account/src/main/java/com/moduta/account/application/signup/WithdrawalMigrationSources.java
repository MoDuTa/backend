package com.moduta.account.application.signup;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-09 시민 회원 탈퇴, F-ACC-29 이관 회원 일괄 등록. 탈퇴 확정과 기관 철회가 같은 보류 원천을 판정한다. */
@Component
@RequiredArgsConstructor
public class WithdrawalMigrationSources {
    private final JdbcClient jdbc;

    public record Source(String tenant, String id) {}

    // 등록 건은 현재 보류만 본다. 등록 전에는 재시도해도 접수의 최초 사유가 그대로이므로 검사 판으로 본인을 대조한다.
    private static final String MATCHED_HOLDS = """
            WITH held AS (
                SELECT tenant_id,source_id,check_id FROM migration_request
                WHERE status='HELD' AND hold_reason IS NOT NULL AND account_id IS NULL
                UNION ALL
                SELECT r.tenant_id,r.source_id,r.check_id FROM migration_receipt r
                WHERE r.closed_at IS NULL AND r.first_result='HELD' AND NOT EXISTS (
                    SELECT FROM migration_request q WHERE q.tenant_id=r.tenant_id
                      AND q.source_id=r.source_id AND q.request_id=r.request_id)
            ), matched AS (
                SELECT h.tenant_id,h.source_id,p.account_id
                FROM held h JOIN migration_match m USING(tenant_id,source_id,check_id)
                JOIN citizen_profile p ON p.phone_key=m.phone_key AND p.phone_key_version=m.phone_key_version
                WHERE migration_identity_result(p,m)='MATCH'
            )
            """;

    public List<Source> lockForWithdrawal(String owner) {
        return jdbc.sql(MATCHED_HOLDS + """
                SELECT s.tenant_id,s.source_id FROM migration_source s
                WHERE s.account_id=:owner OR (s.account_id IS NULL AND NOT s.is_closed AND EXISTS (
                    SELECT FROM matched h WHERE h.tenant_id=s.tenant_id AND h.source_id=s.source_id AND h.account_id=:owner))
                ORDER BY s.tenant_id,s.source_id FOR UPDATE OF s
                """)
                .param("owner", owner)
                .query((rs, n) -> new Source(rs.getString(1), rs.getString(2)))
                .list();
    }

    boolean withdrawalPending(String tenant, String source) {
        return jdbc.sql(MATCHED_HOLDS + """
                SELECT EXISTS(SELECT FROM matched h JOIN account a USING(account_id)
                    WHERE h.tenant_id=? AND h.source_id=? AND a.status='WITHDRAWING')
                """)
                .params(tenant, source)
                .query(Boolean.class)
                .single();
    }
}
