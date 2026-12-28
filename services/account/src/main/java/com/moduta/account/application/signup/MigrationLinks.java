package com.moduta.account.application.signup;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-01 시민 전화번호 회원가입 · F-ACC-29 이관 회원 일괄 등록. 번호 잠금 안에서 두 진입점을 같은 기준으로 판정한다. */
@Component
@RequiredArgsConstructor
class MigrationLinks {
    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final MigrationMatchKeys keys;

    record Completion(
            String userId,
            Instant completedAt,
            List<String> accountRequestIds,
            @Nullable String previousUserId) {}

    record Alert(
            String alertType,
            String targetUserId,
            Instant occurredAt,
            Instant validUntil,
            String priority,
            String causeId,
            String businessId,
            Map<String, String> params) {}

    record Candidate(String tenant, String request, String check, String source) {}

    // 가입은 전국 프로필 하나에 대해 같은 번호로 검사된 건만 찾는다. 이후 모든 갱신과 이벤트는 지역 단위다.
    void onSignup(String user, String phone, Instant now) {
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
                jdbc.sql("""
                    UPDATE migration_request SET status='HELD',hold_reason=?,held_at=?
                    WHERE tenant_id=? AND request_id=? AND status='WAITING'
                    """)
                        .params(reason(decision), Timestamp.from(now), c.tenant(), c.request())
                        .update();
            }
        }
        matched.forEach((tenant, requests) -> complete(tenant, user, requests, now, null));
    }

    static String reason(String decision) {
        return "UNVERIFIABLE".equals(decision) ? "IDENTITY_INCOMPLETE" : decision;
    }

    void complete(String tenant, String user, List<String> requests, Instant now, @Nullable String receipt) {
        var event = outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-12", 1, Completion.class),
                        "first-login-completed-region-" + tenant,
                        tenant + ":" + user,
                        new Completion(user, now, requests, null))
                .withTenant(new TenantId(tenant))
                .withOccurredAt(now));
        for (String request : requests) {
            int rows = jdbc.sql("""
                 UPDATE migration_request SET status='REGISTERED',account_id=?,final_result='LINKED',
                      first_login_event_id=?,first_login_completed_at=?,pass_receipt_id=?,hold_reason=NULL,held_at=NULL
                 WHERE tenant_id=? AND request_id=? AND account_id IS NULL
                   AND ((status='WAITING' AND ?::text IS NULL) OR
                        (status='HELD' AND hold_reason='PASS_REQUIRED' AND ?::text IS NOT NULL))
                 """)
                    .param(user)
                    .param(event)
                    .param(Timestamp.from(now))
                    .param(receipt)
                    .param(tenant)
                    .param(request)
                    .param(receipt)
                    .param(receipt)
                    .update();
            if (rows != 1) throw new IllegalStateException("이관 대기 상태가 변경됐습니다.");
            notifyOwner(user, request, now);
        }
    }

    void notifyOwner(String user, String request, Instant now) {
        outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-11", 1, Alert.class),
                        "account-security-changed",
                        request,
                        new Alert(
                                "ACCOUNT_SECURITY",
                                user,
                                now,
                                now.plusSeconds(86400),
                                "NORMAL",
                                request,
                                request,
                                Map.of("action", "MIGRATION_LINKED")))
                .withOccurredAt(now));
    }
}
