package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.ACC_TEMPORARY_UNAVAILABLE;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-01 시민 전화번호 회원가입 · F-ACC-29 이관 회원 일괄 등록. 번호 잠금 안에서 두 진입점을 같은 기준으로 판정한다. */
@Component
@RequiredArgsConstructor
public class MigrationLinks {
    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final AccountSecurityNotice notices;
    private final MigrationMatchKeys keys;
    private final Clock clock;
    private final CloseMigration close;
    private final WithdrawalMigrationSources withdrawalSources;

    record SignupHold(String accountRequestId, String holdReason, Instant heldAt) {}

    record Completion(
            String userId,
            Instant completedAt,
            List<String> accountRequestIds,
            @Nullable String previousUserId) {}

    record Candidate(String tenant, String request, String check, String source) {}

    // F-ACC-01 가입과 F-ACC-32 번호 변경에서 같은 번호로 검사된 가입 대기를 지역별로 묶는다.
    void onSignup(String user, String phone, Instant now) {
        linkWaiting(user, phone, now, true);
    }

    void onPhoneChange(String user, String phone, Instant now) {
        linkWaiting(user, phone, now, false);
    }

    private void linkWaiting(String user, String phone, Instant now, boolean signingUp) {
        var candidates = jdbc.sql("""
                SELECT r.tenant_id, r.request_id, r.check_id, r.source_id
                FROM migration_match m
                JOIN migration_request r USING (tenant_id,check_id,source_id)
                JOIN migration_source s USING (tenant_id,source_id)
                JOIN migration_scope b USING (tenant_id,migration_id)
                JOIN migration_agency g USING (tenant_id,legacy_org_id)
                JOIN tenant_followup f USING (tenant_id)
                WHERE m.phone_key IN (:phones) AND m.result='CLEAR' AND r.status='WAITING' AND NOT s.is_closed AND s.account_id IS NULL
                  AND f.ended_at IS NULL AND f.is_ready_confirmed
                  AND migration_link_allowed(f.service_opened_at,s.retention_years,clock_timestamp())
                  AND (g.retention_until>:now OR (g.retention_until IS NULL AND f.service_opened_at IS NULL))
                ORDER BY r.tenant_id,r.source_id FOR UPDATE OF s,r FOR SHARE OF f,g
                """)
                .param("phones", keys.phoneKeys(phone))
                .param("now", Timestamp.from(now))
                .query((rs, n) -> new Candidate(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .list();
        Map<String, List<String>> matched = new LinkedHashMap<>();
        for (var c : candidates) {
            var decision = keys.alignStored(c.tenant(), c.check(), c.source())
                    ? jdbc.sql("""
                    SELECT migration_identity_result(p,m) FROM citizen_profile p CROSS JOIN migration_match m
                    WHERE p.account_id=? AND m.tenant_id=? AND m.check_id=? AND m.source_id=?
                    """)
                            .params(user, c.tenant(), c.check(), c.source())
                            .query(String.class)
                            .single()
                    : "SOURCE_UNAVAILABLE";
            if ("MATCH".equals(decision)) {
                matched.computeIfAbsent(c.tenant(), k -> new ArrayList<>()).add(c.request());
            } else {
                // SOURCE_UNAVAILABLE은 가입 시각으로 재처리하는 보류다. 번호 변경을 과거 가입 시각으로 소급하지 않는다.
                if (!signingUp && "SOURCE_UNAVAILABLE".equals(decision)) throw ACC_TEMPORARY_UNAVAILABLE.failure();
                holdSignup(c.tenant(), c.request(), reason(decision), now);
            }
        }
        matched.forEach((tenant, requests) -> complete(tenant, user, requests, now, null));
    }

    // F-ACC-09 A2. 처리 중에 기간만 받은 건은 같은 판을 다시 받아도 UNCHANGED이므로 원복과 함께 재대조한다.
    public void onWithdrawalRestore(String owner) {
        // 이미 만료된 기간은 API-ACC-96이 번호 잠금 없이 반영할 수 있다. 원천 잠금 뒤에 수신 여부를 읽는다.
        var sources = jdbc.sql("""
                WITH locked AS (
                SELECT s.tenant_id,s.source_id,s.retention_years FROM migration_source s
                JOIN migration_request r USING(tenant_id,source_id)
                JOIN migration_match m USING(tenant_id,source_id,check_id)
                WHERE r.status='WAITING' AND s.account_id IS NULL AND NOT s.is_closed
                  AND m.result='CLEAR' AND m.phone_key IN (:phones)
                ORDER BY s.tenant_id,s.source_id FOR UPDATE OF s
                )
                SELECT tenant_id,source_id FROM locked WHERE retention_years IS NOT NULL
                """)
                .param("phones", withdrawalSources.searchKeys(owner, true))
                .query((r, n) -> new WithdrawalMigrationSources.Source(r.getString(1), r.getString(2)))
                .list();
        for (var source : sources) {
            if (!close.expire(source.tenant(), source.id())) afterRetention(source.tenant(), source.id());
        }
    }

    void afterRetention(String tenant, String source) {
        var waiting = jdbc.sql("""
            SELECT r.request_id,r.check_id FROM migration_request r JOIN migration_source s USING(tenant_id,source_id)
            JOIN tenant_followup f USING(tenant_id)
            WHERE r.tenant_id=? AND r.source_id=? AND r.status='WAITING' AND NOT s.is_closed
                AND f.ended_at IS NULL AND f.is_ready_confirmed
                AND migration_link_allowed(f.service_opened_at,s.retention_years,clock_timestamp())
            FOR UPDATE OF r
            """)
                .params(tenant, source)
                .query((r, n) -> new Candidate(tenant, r.getString(1), r.getString(2), source))
                .list();
        for (var row : waiting) {
            if (!keys.alignStored(tenant, row.check(), source)) throw ACC_TEMPORARY_UNAVAILABLE.failure();
            record Owner(String id, String decision) {}
            var owner = jdbc.sql("""
                SELECT a.account_id,migration_identity_result(p,m)
                FROM migration_match m JOIN citizen_profile p ON p.phone_key=m.phone_key AND p.phone_key_version=m.phone_key_version
                JOIN account a ON a.account_id=p.account_id
                WHERE m.tenant_id=? AND m.check_id=? AND m.source_id=? AND a.role_code='CITIZEN' AND a.status='ACTIVE'
                FOR UPDATE OF p,a
                """)
                    .params(tenant, row.check(), source)
                    .query((r, n) -> new Owner(r.getString(1), r.getString(2)))
                    .optional();
            // 계정·원천 잠금 대기 중에 기한이 지날 수 있다. 가입 시각을 소급하는 장애 복구와 구분한다.
            var decision = jdbc.sql("""
                SELECT d.at FROM migration_source s JOIN tenant_followup f USING(tenant_id)
                CROSS JOIN (SELECT clock_timestamp() AS at) d
                WHERE s.tenant_id=? AND s.source_id=? AND f.ended_at IS NULL
                  AND migration_link_allowed(f.service_opened_at,s.retention_years,d.at)
                """)
                    .params(tenant, source)
                    .query((r, n) -> r.getTimestamp(1).toInstant())
                    .optional();
            if (decision.isEmpty()) {
                close.expire(tenant, source);
                return;
            }
            if (owner.isEmpty()) continue;
            var o = owner.get();
            if ("MATCH".equals(o.decision())) complete(tenant, o.id(), List.of(row.request()), decision.get(), null);
            else holdSignup(tenant, row.request(), reason(o.decision()), decision.get());
        }
    }

    private record Pending(String request, boolean expired, boolean retry, boolean memberExpired) {}

    void recheck(
            String tenant,
            String migration,
            RegisterMigration.Member member,
            RegisterMigration.Checked match,
            boolean retryOrdered) {
        var pending = jdbc.sql("""
            SELECT r.request_id, coalesce((s.retention_years IS NOT NULL AND f.service_opened_at IS NULL AND g.retention_until<=clock_timestamp()),false),
                   r.first_result='WAITING' AND r.hold_reason='SOURCE_UNAVAILABLE' AND f.is_ready_confirmed
                    AND (f.service_opened_at IS NULL OR g.retention_until IS NOT NULL)
                    AND migration_link_allowed(f.service_opened_at,s.retention_years,clock_timestamp()),
                   migration_deadline(f.service_opened_at,s.retention_years)<=clock_timestamp()
            FROM migration_request r JOIN migration_source s USING(tenant_id,source_id)
            JOIN migration_scope b USING(tenant_id,migration_id)
            JOIN migration_agency g USING(tenant_id,legacy_org_id) JOIN tenant_followup f USING(tenant_id)
            WHERE r.tenant_id=? AND r.migration_id=? AND r.source_id=? AND r.check_id=?
                AND r.previous_request_id IS NOT DISTINCT FROM ?
                AND (r.request_id=? OR (((s.retention_years IS NOT NULL AND f.service_opened_at IS NULL AND g.retention_until<=clock_timestamp()) OR migration_deadline(f.service_opened_at,s.retention_years)<=clock_timestamp()) AND r.original_request_id IS NULL
                    AND NOT EXISTS (SELECT FROM migration_request other WHERE other.tenant_id=r.tenant_id AND other.request_id=?)
                    AND NOT EXISTS (SELECT FROM migration_request next WHERE next.tenant_id=r.tenant_id
                        AND next.source_id=r.source_id AND next.previous_request_id=r.request_id)))
                AND (r.status='WAITING' OR (r.status='HELD' AND r.hold_reason IS NOT NULL))
                AND NOT s.is_closed AND s.account_id IS NULL AND f.ended_at IS NULL
            FOR UPDATE OF s,r FOR SHARE OF f,g
            """)
                .params(tenant, migration, match.source(), match.checkId())
                .param(member.previousRequestId())
                .params(member.accountRequestId(), member.accountRequestId())
                .query((r, n) -> new Pending(r.getString(1), r.getBoolean(2), r.getBoolean(3), r.getBoolean(4)))
                .optional();
        if (pending.isEmpty()) return;
        var row = pending.get();
        if (row.memberExpired()) {
            close.expire(tenant, match.source());
        } else if (row.expired()) {
            jdbc.sql("""
                UPDATE migration_request SET status='CLOSED',closed_at=clock_timestamp(),hold_reason=NULL,held_at=NULL
                WHERE tenant_id=? AND request_id=? AND account_id IS NULL AND status IN ('WAITING','HELD')
                """).params(tenant, row.request()).update();
        } else if (retryOrdered && row.retry() && row.request().equals(member.accountRequestId())) {
            retrySignup(tenant, member.accountRequestId(), match);
        }
    }

    private record RetryOwner(String id, Instant joinedAt, String decision) {}

    private void retrySignup(String tenant, String request, RegisterMigration.Checked match) {
        if (!keys.alignStored(tenant, match.checkId(), match.source())) return;
        // 가입 때 held_at과 joined_at을 같은 시각으로 기록한다. 이후 번호를 넘겨받은 회원에게 연결하지 않는다.
        var owner = jdbc.sql("""
            SELECT a.account_id,a.joined_at,migration_identity_result(p,m)
            FROM migration_request r JOIN migration_match m USING(tenant_id,check_id,source_id)
            JOIN citizen_profile p ON p.phone_key=m.phone_key AND p.phone_key_version=m.phone_key_version
            JOIN account a ON a.account_id=p.account_id
            WHERE r.tenant_id=? AND r.request_id=? AND r.hold_reason='SOURCE_UNAVAILABLE'
              AND a.role_code='CITIZEN' AND a.status='ACTIVE' AND a.joined_at=r.held_at AND p.verified_at<=a.joined_at
            FOR UPDATE OF p,a
            """)
                .params(tenant, request)
                .query((r, n) ->
                        new RetryOwner(r.getString(1), r.getTimestamp(2).toInstant(), r.getString(3)))
                .optional();
        if (owner.isEmpty()) return;
        var o = owner.get();
        if ("MATCH".equals(o.decision())) {
            // 지역의 기한 판정에는 최초 가입 시각을, 본인 알림에는 실제 연결 확정 시각을 쓴다.
            complete(tenant, o.id(), List.of(request), o.joinedAt(), null, clock.instant());
        } else if (mismatch(o.decision())) {
            holdSignup(tenant, request, o.decision(), clock.instant());
        }
    }

    private static boolean mismatch(String reason) {
        return "NAME_MISMATCH".equals(reason) || "BIRTH_DATE_MISMATCH".equals(reason);
    }

    // F-ACC-29 E8. 미연결 원천의 소유자는 확인되지 않았다. 메시지 키와 본문 모두 회원 번호를 쓰지 않는다.
    private void holdSignup(String tenant, String request, String reason, Instant now) {
        var held = jdbc.sql("""
                UPDATE migration_request SET status='HELD',hold_reason=?,held_at=?
                WHERE tenant_id=? AND request_id=? AND account_id IS NULL AND first_result='WAITING'
                  AND (status='WAITING' OR (status='HELD' AND hold_reason='SOURCE_UNAVAILABLE'))
                RETURNING held_at
                """)
                .params(reason, Timestamp.from(now), tenant, request)
                .query((row, n) -> row.getTimestamp(1).toInstant())
                .optional();
        if (held.isEmpty() || !mismatch(reason)) return;
        var at = held.get();
        outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-14", 1, SignupHold.class),
                        "first-login-completed-region-" + tenant,
                        tenant + ":" + request,
                        new SignupHold(request, reason, at))
                .withTenant(new TenantId(tenant))
                .withOccurredAt(at));
    }

    static String reason(String decision) {
        return "UNVERIFIABLE".equals(decision) ? "IDENTITY_INCOMPLETE" : decision;
    }

    void complete(String tenant, String user, List<String> requests, Instant now, @Nullable String receipt) {
        complete(tenant, user, requests, now, receipt, now);
    }

    private void complete(
            String tenant,
            String user,
            List<String> requests,
            Instant completedAt,
            @Nullable String receipt,
            Instant alertAt) {
        var event = outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-12", 1, Completion.class),
                        "first-login-completed-region-" + tenant,
                        tenant + ":" + user,
                        new Completion(user, completedAt, requests, null))
                .withTenant(new TenantId(tenant))
                .withOccurredAt(completedAt));
        for (String request : requests) {
            int rows = jdbc.sql("""
                 UPDATE migration_request SET status='REGISTERED',account_id=?,final_result='LINKED',
                      first_login_event_id=?,first_login_completed_at=?,pass_receipt_id=?,hold_reason=NULL,held_at=NULL
                 WHERE tenant_id=? AND request_id=? AND account_id IS NULL
                   AND (((status='WAITING' OR (status='HELD' AND first_result='WAITING' AND hold_reason='SOURCE_UNAVAILABLE'))
                       AND ?::text IS NULL) OR
                        (status='HELD' AND hold_reason='PASS_REQUIRED' AND ?::text IS NOT NULL))
                 """)
                    .param(user)
                    .param(event)
                    .param(Timestamp.from(completedAt))
                    .param(receipt)
                    .param(tenant)
                    .param(request)
                    .param(receipt)
                    .param(receipt)
                    .update();
            if (rows != 1) throw new IllegalStateException("이관 대기 상태가 변경됐습니다.");
            notifyOwner(user, request, alertAt);
        }
    }

    void notifyOwner(String user, String request, Instant now) {
        notices.notifyOwner(user, request, now, "MIGRATION_LINKED");
    }
}
