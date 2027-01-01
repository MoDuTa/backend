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
    Outcome referenceError(String tenant, Command c, Member x, Checked match) {
        var held = Outcome.held("DATA_REF_MISMATCH");
        if (match.closed() || match.refHash() == null || !"CLEAR".equals(match.verdict())) return held;
        // 가입 대기는 소유자가 없어도 이미 접수한 건이다. 같은 요청이면 미등록 오류 근거를 새로 쓰지 않는다.
        var accepted = jdbc.sql("""
                SELECT (migration_id,source_id,check_id,previous_request_id) IS NOT DISTINCT FROM (?,?,?,?)
                FROM migration_request WHERE tenant_id=? AND request_id=? AND first_result IN ('WAITING','LINKED','CREATED')
                """)
                .params(c.migrationRef(), match.source(), match.checkId())
                .param(x.previousRequestId())
                .params(tenant, x.accountRequestId())
                .query(Boolean.class)
                .optional();
        if (accepted.isPresent()) return accepted.get() ? held : Outcome.held("REQUEST_CHANGED");
        if (x.previousRequestId() != null) return held;
        String hash = AccountInputs.digest(x.memberDataRef());
        if (jdbc.sql("""
                SELECT EXISTS(SELECT FROM migration_receipt WHERE tenant_id=? AND migration_id=? AND source_id=?
                    AND check_id=? AND request_id=? AND rejected_ref_hash=? AND first_reason='DATA_REF_MISMATCH')
                """)
                .params(tenant, c.migrationRef(), match.source(), match.checkId(), x.accountRequestId(), hash)
                .query(Boolean.class)
                .single()) return held;
        if (jdbc.sql("""
                SELECT s.source_id FROM migration_source s JOIN tenant_followup f USING(tenant_id)
                JOIN migration_check c USING(tenant_id)
                WHERE s.tenant_id=? AND s.source_id=? AND s.account_id IS NULL AND NOT s.is_closed
                  AND f.is_ready_confirmed AND f.ended_at IS NULL AND c.check_id=? AND c.status='DONE'
                  AND c.migration_id=? AND c.request_hash IS NOT NULL AND NOT c.is_replay_purged
                  AND EXISTS (SELECT FROM migration_match m WHERE m.tenant_id=s.tenant_id AND m.check_id=c.check_id
                      AND m.source_id=s.source_id AND m.member_ref_hash=? AND m.result='CLEAR')
                FOR UPDATE OF s
                """)
                .params(tenant, match.source(), match.checkId(), c.migrationRef(), match.refHash())
                .query(String.class)
                .optional()
                .isEmpty()) return held;
        int saved = jdbc.sql("""
                INSERT INTO migration_receipt AS h(tenant_id,migration_id,source_id,check_id,request_id,
                    member_ref_hash,rejected_ref_hash,first_result,first_reason)
                SELECT :tenant,:migration,:source,:check,:id,:expected,:hash,'HELD','DATA_REF_MISMATCH'
                WHERE NOT EXISTS(SELECT FROM migration_request
                    WHERE request_id=:id OR (tenant_id=:tenant AND source_id=:source))
                  AND NOT EXISTS(SELECT FROM migration_receipt WHERE tenant_id=:tenant AND source_id=:source AND request_id<>:id)
                ON CONFLICT(request_id) DO UPDATE SET request_id=excluded.request_id
                  WHERE (h.tenant_id,h.migration_id,h.source_id,h.check_id,h.member_ref_hash,h.rejected_ref_hash)
                    =(excluded.tenant_id,excluded.migration_id,excluded.source_id,excluded.check_id,excluded.member_ref_hash,excluded.rejected_ref_hash)
                """)
                .param("tenant", tenant)
                .param("migration", c.migrationRef())
                .param("source", match.source())
                .param("check", match.checkId())
                .param("id", x.accountRequestId())
                .param("hash", hash)
                .param("expected", match.refHash())
                .update();
        return saved == 1 ? held : Outcome.held("REQUEST_CHANGED");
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
            WHERE v.tenant_id=:tenant AND v.source_id=:source AND v.check_id=:check AND v.result='CLEAR'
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
