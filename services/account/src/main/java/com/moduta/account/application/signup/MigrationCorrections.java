package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.RegisterMigration.*;
import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import com.moduta.account.domain.AccountInputs;
import com.moduta.account.infra.migration.MigrationPassInbox;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-29 이관 회원 일괄 등록 E2·E8·E10. 원천을 잠근 뒤 정정 전 판과 소유자를 다시 확인한다. */
@Component
@RequiredArgsConstructor
class MigrationCorrections {
    private final JdbcClient jdbc;
    private final Clock clock;
    private final Outbox outbox;
    private final MigrationPassInbox inbox;
    private final MigrationLinks links;

    // 잘못 보낸 참조를 열거나 다른 회원에게서 찾지 않는다. 검사한 본인 참조와 구분해 해시만 남긴다.
    Outcome referenceError(String tenant, Command c, Member x, Checked match, boolean intakeEnabled) {
        var held = Outcome.held("DATA_REF_MISMATCH");
        var changed = Outcome.held("REQUEST_CHANGED");
        // 전국에서 유일한 요청 번호를 먼저 대조한다. 정정 때 편입한 직전 참조 오류는 아래의 오류 근거로만 확인한다.
        var request = jdbc.sql("""
                SELECT (tenant_id,migration_id,source_id,coalesce(r.check_id,h.check_id),previous_request_id)
                    IS NOT DISTINCT FROM (?,?,?,?,?)
                FROM migration_request r
                -- 종료 시 요청의 검사 번호를 파기해도 접수 근거에는 남는다.
                LEFT JOIN migration_receipt h USING(tenant_id,migration_id,source_id,request_id)
                WHERE request_id=? AND r.first_reason IS DISTINCT FROM 'DATA_REF_MISMATCH'
                """)
                .params(tenant, c.migrationRef(), match.source(), match.checkId())
                .param(x.previousRequestId())
                .param(x.accountRequestId())
                .query(Boolean.class)
                .optional();
        if (request.isPresent()) return request.get() ? held : changed;
        String hash = AccountInputs.digest(x.memberDataRef());
        // 중복 접수 번호나 미등록 오류 번호는 요청 표에 없을 수 있다.
        record Receipt(boolean sameScope, boolean rejected, boolean sameHash) {}
        var receipt = jdbc.sql("""
                SELECT (tenant_id,migration_id,source_id,check_id)=(?,?,?,?),
                    rejected_ref_hash IS NOT NULL,rejected_ref_hash=?
                FROM migration_receipt WHERE request_id=?
                """)
                .params(tenant, c.migrationRef(), match.source(), match.checkId(), hash, x.accountRequestId())
                .query((rs, n) -> new Receipt(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3)))
                .optional();
        if (receipt.isPresent()) {
            var old = receipt.get();
            if (!old.sameScope()) return changed;
            if (old.rejected()) return x.previousRequestId() == null && old.sameHash() ? held : changed;
        }
        // 신규 접수 중지 중에도 번호 대조는 계속하되 미등록 오류 근거는 남기지 않는다.
        boolean canRecord = intakeEnabled
                && receipt.isEmpty()
                && x.previousRequestId() == null
                && !match.closed()
                && match.refHash() != null
                && "CLEAR".equals(match.verdict())
                && lockUnownedSource(tenant, c, match);
        // 중복 전송은 현재 요청과 판·직전 번호가 같아야 한다. 새 판의 정정은 직전 보류 근거를 따로 대조한다.
        var duplicate = jdbc.sql("""
                SELECT (migration_id,coalesce(r.check_id,h.check_id),previous_request_id) IS NOT DISTINCT FROM (?,?,?)
                FROM migration_request r
                LEFT JOIN migration_receipt h USING(tenant_id,migration_id,source_id,request_id)
                WHERE tenant_id=? AND source_id=? AND r.first_reason IS DISTINCT FROM 'DATA_REF_MISMATCH'
                  AND (original_request_id IS NULL OR previous_request_id IS NOT NULL)
                  AND NOT EXISTS (SELECT FROM migration_request next WHERE next.tenant_id=r.tenant_id
                      AND next.source_id=r.source_id AND next.previous_request_id=r.request_id)
                ORDER BY r.created_at DESC LIMIT 1
                """)
                .params(c.migrationRef(), match.checkId())
                .param(x.previousRequestId())
                .params(tenant, match.source())
                .query(Boolean.class)
                .optional();
        if (duplicate.orElse(false)) return held;
        if (x.previousRequestId() != null)
            return findPrior(tenant, c, x, match, true).isPresent() ? held : changed;
        if (duplicate.isPresent() || missingReference(tenant, x, match)) return changed;
        if (canRecord) recordReferenceError(tenant, c, x, match, hash);
        return held;
    }

    private boolean lockUnownedSource(String tenant, Command c, Checked match) {
        return jdbc.sql("""
                SELECT s.source_id FROM migration_source s JOIN tenant_followup f USING(tenant_id)
                JOIN migration_check c USING(tenant_id)
                WHERE s.tenant_id=? AND s.source_id=? AND s.account_id IS NULL AND NOT s.is_closed
                  AND f.is_ready_confirmed AND f.ended_at IS NULL AND c.check_id=? AND c.status='DONE'
                  AND c.migration_id=? AND c.request_hash IS NOT NULL AND NOT c.is_replay_purged
                  AND EXISTS (SELECT FROM migration_match m WHERE m.tenant_id=s.tenant_id AND m.check_id=c.check_id
                      AND m.source_id=s.source_id AND m.member_ref_hash=? AND m.result='CLEAR')
                FOR UPDATE OF s
                """)
                .params(tenant, match.source(), match.checkId(), c.migrationRef())
                .param(match.refHash())
                .query(String.class)
                .optional()
                .isPresent();
    }

    // 일시 보류처럼 접수 근거만 남은 원천도 미등록 참조 오류로 바꾸지 않는다.
    private void recordReferenceError(String tenant, Command c, Member x, Checked match, String hash) {
        jdbc.sql("""
                INSERT INTO migration_receipt(tenant_id,migration_id,source_id,check_id,request_id,
                    member_ref_hash,rejected_ref_hash,first_result,first_reason)
                SELECT :tenant,:migration,:source,:check,:id,:expected,:hash,'HELD','DATA_REF_MISMATCH'
                WHERE NOT EXISTS(SELECT FROM migration_request
                    WHERE request_id=:id OR (tenant_id=:tenant AND source_id=:source))
                  AND NOT EXISTS(SELECT FROM migration_receipt WHERE tenant_id=:tenant AND source_id=:source)
                ON CONFLICT(request_id) DO NOTHING
                """)
                .param("tenant", tenant)
                .param("migration", c.migrationRef())
                .param("source", match.source())
                .param("check", match.checkId())
                .param("id", x.accountRequestId())
                .param("hash", hash)
                .param("expected", match.refHash())
                .update();
    }

    enum Kind {
        REFERENCE,
        UNREGISTERED,
        WAITING,
        REGISTERED
    }

    record Prior(
            Kind kind,
            String request,
            String reason,
            @Nullable String owner,
            String result) {}

    // 전송 오류만 있는 원천에는 새 번호만 보낸 등록도 허용하지 않는다.
    boolean missingReference(String tenant, Member x, Checked m) {
        return jdbc.sql("""
            SELECT EXISTS(SELECT FROM migration_receipt h WHERE h.first_reason='DATA_REF_MISMATCH'
                AND (h.request_id=:id OR (h.tenant_id=:tenant AND h.source_id=:source
                    AND h.request_id IS DISTINCT FROM :previous
                    AND NOT EXISTS(SELECT FROM migration_request r WHERE r.tenant_id=h.tenant_id
                        AND r.source_id=h.source_id AND r.previous_request_id=h.request_id))))
            """)
                .param("id", x.accountRequestId())
                .param("tenant", tenant)
                .param("source", m.source())
                .param("previous", x.previousRequestId())
                .query(Boolean.class)
                .single();
    }

    Optional<Prior> prior(String tenant, Command c, Member x, Checked m) {
        return findPrior(tenant, c, x, m, false);
    }

    private Optional<Prior> findPrior(String tenant, Command c, Member x, Checked m, boolean referenceOnly) {
        if (x.previousRequestId() == null || x.accountRequestId().equals(x.previousRequestId()))
            return Optional.empty();
        return jdbc.sql("""
            SELECT CASE WHEN r.request_id IS NULL THEN 'REFERENCE' WHEN r.status='REGISTERED' THEN 'REGISTERED'
                        WHEN r.first_result='WAITING' THEN 'WAITING' ELSE 'UNREGISTERED' END,
                   coalesce(r.hold_reason,h.first_reason),r.account_id,coalesce(r.first_result,h.first_result)
            FROM migration_check current_check JOIN migration_match v USING(tenant_id,check_id)
            LEFT JOIN migration_request r ON r.tenant_id=v.tenant_id AND r.source_id=v.source_id
                 AND r.migration_id=:migration AND r.request_id=:prior
            LEFT JOIN migration_receipt h ON h.tenant_id=v.tenant_id AND h.source_id=v.source_id
                 AND h.migration_id=:migration AND h.request_id=:prior
            JOIN migration_check old ON old.tenant_id=v.tenant_id AND old.check_id=coalesce(r.check_id,h.check_id)
            WHERE v.tenant_id=:tenant AND v.source_id=:source AND v.check_id=:check
              -- 전화번호 중복 정정판은 참조 오류를 분류할 때만 이전 판의 보류 번호를 대조한다.
              AND (v.result='CLEAR' OR (:referenceOnly AND v.result='DUPLICATE' AND r.request_id IS NOT NULL))
              AND current_check.status='DONE' AND current_check.migration_id=:migration
              AND current_check.legacy_org_id=old.legacy_org_id AND old.status='DONE'
              AND (old.migration_id IS NULL OR old.migration_id=:migration)
              AND r.handover_ref IS NULL AND h.closed_at IS NULL
              AND NOT EXISTS(SELECT FROM migration_request q WHERE q.tenant_id=v.tenant_id AND q.source_id=v.source_id
                    AND q.previous_request_id=:prior)
              AND NOT EXISTS(SELECT FROM migration_receipt used WHERE used.request_id=:id)
              AND NOT EXISTS(SELECT FROM migration_request used WHERE used.request_id=:id)
              AND ((r.status IN ('HELD','REGISTERED') AND r.hold_reason IN ('NAME_MISMATCH','BIRTH_DATE_MISMATCH')
                    AND old.check_id<>v.check_id AND old.created_at<current_check.created_at)
                OR (r.request_id IS NULL AND h.first_reason='DATA_REF_MISMATCH' AND h.first_result='HELD'
                    AND old.check_id=v.check_id AND NOT old.is_replay_purged AND old.request_hash IS NOT NULL
                    AND h.member_ref_hash=v.member_ref_hash AND h.rejected_ref_hash<>v.member_ref_hash
                    AND NOT EXISTS(SELECT FROM migration_request q WHERE q.tenant_id=v.tenant_id AND q.source_id=v.source_id)
                    AND NOT EXISTS(SELECT FROM migration_receipt q WHERE q.tenant_id=v.tenant_id AND q.source_id=v.source_id
                        AND q.request_id<>:prior)))
            """)
                .param("tenant", tenant)
                .param("migration", c.migrationRef())
                .param("source", m.source())
                .param("check", m.checkId())
                .param("prior", x.previousRequestId())
                .param("referenceOnly", referenceOnly)
                .param("id", x.accountRequestId())
                .query((rs, n) -> new Prior(
                        Kind.valueOf(rs.getString(1)),
                        Objects.requireNonNull(x.previousRequestId()),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getString(4)))
                .optional();
    }

    // 수신함은 트랜잭션 밖에서만 읽는다. 증빙에 서명한 최초 접수 번호가 원천을 식별한다.
    Map<String, MigrationPassInbox.Proof> proofs(String tenant) {
        var proofs = new HashMap<String, MigrationPassInbox.Proof>();
        for (var proof : inbox.proofs(tenant)) proofs.put(proof.request(), proof);
        return proofs;
    }

    void lockReceipt(String receipt) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,1702))")
                .param(receipt)
                .query()
                .singleRow();
    }

    boolean verified(String tenant, Prior prior, String user, MigrationPassInbox.Proof proof) {
        if (!proof.user().equals(user) || !proof.request().equals(prior.request()) || !tenant.equals(proof.tenant()))
            return false;
        return jdbc.sql("""
            SELECT EXISTS(SELECT FROM migration_request r JOIN citizen_profile p ON p.account_id=?
                JOIN account a ON a.account_id=p.account_id
                WHERE r.tenant_id=? AND r.request_id=? AND r.status='HELD' AND r.first_result='WAITING'
                    AND r.account_id IS NULL AND p.verified_at IS NOT NULL AND a.status='ACTIVE'
                    AND date_trunc('second',greatest(r.held_at,p.verified_at,a.joined_at))<=?
                    AND clock_timestamp()>=? AND clock_timestamp()<?
                    AND NOT EXISTS(SELECT FROM migration_request used WHERE used.pass_receipt_id=?))
            """)
                .params(
                        user,
                        tenant,
                        prior.request(),
                        Timestamp.from(proof.issued()),
                        Timestamp.from(proof.issued()),
                        Timestamp.from(proof.expires()),
                        proof.receipt())
                .query(Boolean.class)
                .single();
    }

    boolean prepare(String tenant, Prior prior, Checked m) {
        if (prior.kind() == Kind.REFERENCE) {
            // 정정이 성립할 때만 FK 대상인 직전 오류를 등록 이력에 편입한다. 최초 접수로 세지 않는다.
            return jdbc.sql("""
                INSERT INTO migration_request(tenant_id,migration_id,source_id,check_id,request_id,input_hash,
                    first_result,first_reason,status)
                SELECT tenant_id,migration_id,source_id,check_id,request_id,?,first_result,first_reason,'HELD'
                FROM migration_receipt WHERE tenant_id=? AND request_id=? AND source_id=? AND check_id=?
                    AND first_reason='DATA_REF_MISMATCH' AND closed_at IS NULL
                ON CONFLICT(request_id) DO NOTHING
                """)
                            .params(m.hash(), tenant, prior.request(), m.source(), m.checkId())
                            .update()
                    == 1;
        }
        return jdbc.sql("""
            UPDATE migration_request SET hold_reason=NULL,held_at=NULL
            WHERE tenant_id=? AND request_id=? AND source_id=? AND check_id<>? AND status='HELD' AND account_id IS NULL
                AND hold_reason IN ('NAME_MISMATCH','BIRTH_DATE_MISMATCH')
            """)
                        .params(tenant, prior.request(), m.source(), m.checkId())
                        .update()
                == 1;
    }

    Outcome release(String tenant, Command c, Member x, Checked m, Prior prior, String user) {
        if (!user.equals(prior.owner())) return Outcome.held("OWNER_CONFLICT");
        int rows = jdbc.sql("""
            INSERT INTO migration_request(tenant_id,migration_id,request_id,source_id,check_id,input_hash,
                previous_request_id,original_request_id,account_id,first_result,final_result,status)
            SELECT ?,?,?,?,?,?,?,?,?,?,?,'REGISTERED'
            FROM migration_source s JOIN tenant_followup f USING(tenant_id)
            WHERE s.tenant_id=? AND s.source_id=? AND s.account_id=? AND NOT s.is_closed
                AND migration_link_allowed(f.service_opened_at,s.retention_years,clock_timestamp())
            ON CONFLICT(request_id) DO NOTHING
            """)
                .params(
                        tenant,
                        c.migrationRef(),
                        x.accountRequestId(),
                        m.source(),
                        m.checkId(),
                        m.hash(),
                        prior.request(),
                        prior.request(),
                        user,
                        prior.result(),
                        prior.result(),
                        tenant,
                        m.source(),
                        user)
                .update();
        if (rows == 0) return Outcome.held("REQUEST_CHANGED");
        if (jdbc.sql("""
            UPDATE migration_request SET hold_reason=NULL,held_at=NULL
            WHERE tenant_id=? AND request_id=? AND source_id=? AND status='REGISTERED' AND account_id=? AND hold_reason=?
            """)
                        .params(tenant, prior.request(), m.source(), user, prior.reason())
                        .update()
                != 1) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        var at = clock.instant();
        outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-13", 1, FirstLoginRegistrations.HoldNotice.class),
                        "first-login-completed-region-" + tenant,
                        tenant + ":" + user,
                        new FirstLoginRegistrations.HoldNotice(
                                user, List.of(prior.request()), "RELEASED", prior.reason(), at))
                .withTenant(new TenantId(tenant))
                .withOccurredAt(at));
        return new Outcome(prior.result(), user, false, null, null, prior.request());
    }

    Outcome linked(String tenant, String source, String original) {
        return jdbc.sql("""
            SELECT account_id,first_login_completed_at FROM migration_request
             WHERE tenant_id=? AND source_id=? AND previous_request_id=? AND status='REGISTERED'
                AND pass_receipt_id IS NOT NULL AND hold_reason IS NULL
            """)
                .params(tenant, source, original)
                .query((rs, n) -> new Outcome(
                        "LINKED", rs.getString(1), false, rs.getTimestamp(2).toInstant(), null, original))
                .optional()
                .orElseGet(() -> Outcome.held("REQUEST_CHANGED"));
    }

    void complete(String tenant, String request, String user, MigrationPassInbox.Proof proof) {
        var now = jdbc.sql("SELECT clock_timestamp()")
                .query(Timestamp.class)
                .single()
                .toInstant();
        if (!now.isBefore(proof.expires())) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        links.complete(tenant, user, List.of(request), now, null);
        if (jdbc.sql("""
                UPDATE migration_request SET pass_receipt_id=? WHERE tenant_id=? AND request_id=?
                 AND status='REGISTERED' AND first_result='WAITING' AND previous_request_id IS NOT NULL
                """).params(proof.receipt(), tenant, request).update() != 1)
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
    }
}
