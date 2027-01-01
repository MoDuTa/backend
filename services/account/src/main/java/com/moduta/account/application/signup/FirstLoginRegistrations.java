package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.FirstLoginProofs.Identity;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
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

/** F-ACC-30 이관 회원 첫 로그인. 인증과 확정은 같은 기준으로 원천별 제공 항목만 대조한다. */
@Component
@RequiredArgsConstructor
class FirstLoginRegistrations {
    private final JdbcClient jdbc;
    private final PersonalData data;
    private final CloseMigration close;
    private final Outbox outbox;

    record Held(String tenant, String reason) {}

    record HoldNotice(
            String userId, List<String> accountRequestIds, String changeType, String holdReason, Instant changedAt) {}

    record Decision(@Nullable AccountError denial, Map<String, List<String>> matched, Map<Held, List<String>> held) {}

    private record Item(
            String tenant,
            String request,
            String source,
            boolean received,
            boolean opened,
            boolean expired,
            String hold,
            String phone,
            long phoneVersion,
            String name,
            long nameVersion,
            String birth,
            long birthVersion) {}

    Decision inspect(String user, Identity input, Instant at, boolean completing) {
        // API-ACC-93과 동일한 계정 → 원천 → 요청 순서. 개시·종료와 보관 기간도 확정까지 고정한다.
        if (completing) jdbc.sql("""
            SELECT source_id FROM migration_source WHERE account_id=? AND NOT is_closed
            ORDER BY tenant_id,source_id FOR UPDATE
            """).param(user).query(String.class).list();
        var rows = jdbc.sql("""
            SELECT r.tenant_id,r.request_id,r.source_id,s.retention_years IS NOT NULL,
              f.service_opened_at<=?,migration_deadline(f.service_opened_at,s.retention_years)<=?,
              r.hold_reason,m.phone_key,m.phone_key_version,m.identity_key,m.identity_key_version,m.birth_date_key,m.birth_date_key_version
            FROM migration_request r JOIN migration_source s USING(tenant_id,source_id)
            JOIN tenant_followup f ON f.tenant_id=r.tenant_id
            LEFT JOIN LATERAL registration_match(r) m ON m.result='CLEAR'
            WHERE r.account_id=? AND s.account_id=r.account_id AND r.status='REGISTERED'
              AND NOT s.is_closed AND r.first_login_event_id IS NULL AND f.ended_at IS NULL
            ORDER BY r.tenant_id,r.source_id,r.request_id FOR UPDATE OF r FOR SHARE OF f
            """)
                .params(Timestamp.from(at), Timestamp.from(at), user)
                .query((r, n) -> new Item(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getBoolean(4),
                        r.getBoolean(5),
                        r.getBoolean(6),
                        r.getString(7),
                        r.getString(8),
                        r.getLong(9),
                        r.getString(10),
                        r.getLong(11),
                        r.getString(12),
                        r.getLong(13)))
                .list();
        Map<String, List<String>> matched = new LinkedHashMap<>();
        Map<Held, List<String>> held = new LinkedHashMap<>();
        Set<String> expired = new HashSet<>();
        boolean openedMatch = false, blocked = false;
        String name = AccountInputs.identityName(input.name());
        for (var item : rows) {
            if (item.expired()) {
                if (completing && expired.add(item.source()))
                    close.expireAtFirstLogin(item.tenant(), item.source(), user, at);
                continue;
            }
            if (!item.received()) continue;
            if ("PHONE_INVALID".equals(item.hold())) blocked = true;
            if (item.hold() != null) continue;
            if (item.phone() == null || !item.phone().equals(data.digest("phone", item.phoneVersion(), input.phone())))
                throw ACC_TEMPORARY_UNAVAILABLE.failure();
            if (item.name() == null && item.birth() == null) continue;
            boolean sameName = item.name() == null
                    || item.name()
                            .equals(data.digest("identity", item.nameVersion(), "PHONE_NAME", input.phone(), name));
            boolean sameBirth = item.birth() == null
                    || item.birth()
                            .equals(data.digest(
                                    "birth-date",
                                    item.birthVersion(),
                                    "PHONE_BIRTH_DATE",
                                    input.phone(),
                                    input.birth()));
            if (sameName && sameBirth) {
                matched.computeIfAbsent(item.tenant(), k -> new ArrayList<>()).add(item.request());
                openedMatch |= item.opened();
            } else {
                var key = new Held(item.tenant(), sameName ? "BIRTH_DATE_MISMATCH" : "NAME_MISMATCH");
                held.computeIfAbsent(key, k -> new ArrayList<>()).add(item.request());
            }
        }
        AccountError denial = null;
        if (blocked || (matched.isEmpty() && held.isEmpty())) denial = ACC_FIRST_LOGIN_UNAVAILABLE;
        else if (matched.isEmpty()) denial = ACC_FIRST_LOGIN_IDENTITY_MISMATCH;
        else if (!openedMatch) denial = ACC_SERVICE_NOT_OPENED;
        return new Decision(denial, matched, held);
    }

    // D-ACC-77. DB 제약이 기관 키 버전으로 일치·보류를 확인한 다음 프로필만 최신화한다.
    void profile(String user, Identity input, Instant at, boolean latest) {
        long nameKey = data.version("identity"), birthKey = data.version("birth-date");
        if (!latest) {
            var versions = jdbc.sql("SELECT * FROM first_login_key_versions(?,?,?)")
                    .params(user, nameKey, birthKey)
                    .query((r, n) -> new long[] {r.getLong(1), r.getLong(2)})
                    .single();
            nameKey = versions[0];
            birthKey = versions[1];
        }
        if (jdbc.sql("""
            UPDATE citizen_profile SET verified_at=?,identity_key_source='PHONE_NAME',identity_key=?,identity_key_version=?,
              birth_date_key=?,birth_date_key_version=?,name_cipher=?,birth_date_cipher=?
            WHERE account_id=? AND phone_key=? AND phone_key_version=?
            """)
                        .params(
                                Timestamp.from(at),
                                data.digest(
                                        "identity",
                                        nameKey,
                                        "PHONE_NAME",
                                        input.phone(),
                                        AccountInputs.identityName(input.name())),
                                nameKey,
                                data.digest("birth-date", birthKey, "PHONE_BIRTH_DATE", input.phone(), input.birth()),
                                birthKey,
                                data.seal("citizen_profile", user, "name_cipher", input.name()),
                                data.seal("citizen_profile", user, "birth_date_cipher", input.birth()),
                                user,
                                data.digest("phone", data.version("phone"), input.phone()),
                                data.version("phone"))
                        .update()
                != 1) throw ACC_TEMPORARY_UNAVAILABLE.failure();
    }

    void hold(String user, Decision decision, Instant at) {
        decision.held().forEach((key, ids) -> {
            int count = jdbc.sql("""
                UPDATE migration_request SET hold_reason=:reason,held_at=:at
                WHERE tenant_id=:tenant AND account_id=:user AND request_id IN (:ids) AND status='REGISTERED'
                  AND hold_reason IS NULL AND first_login_event_id IS NULL
                """)
                    .param("reason", key.reason())
                    .param("at", Timestamp.from(at))
                    .param("tenant", key.tenant())
                    .param("user", user)
                    .param("ids", ids)
                    .update();
            if (count != ids.size()) throw ACC_TEMPORARY_UNAVAILABLE.failure();
            outbox.add(OutboxEvent.of(
                            new EventType<>("EV-ACC-13", 1, HoldNotice.class),
                            "first-login-completed-region-" + key.tenant(),
                            key.tenant() + ":" + user,
                            new HoldNotice(user, ids, "HELD", key.reason(), at))
                    .withTenant(new TenantId(key.tenant()))
                    .withOccurredAt(at));
        });
    }

    void complete(String user, Decision decision, Instant at) {
        decision.matched().forEach((tenant, ids) -> completeRegion(user, tenant, ids, at));
    }

    void completeRegion(String user, String tenant, List<String> ids, Instant at) {
        var event = outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-12", 1, MigrationLinks.Completion.class),
                        "first-login-completed-region-" + tenant,
                        tenant + ":" + user,
                        new MigrationLinks.Completion(user, at, ids, null))
                .withTenant(new TenantId(tenant))
                .withOccurredAt(at));
        int count = jdbc.sql("""
                UPDATE migration_request SET first_login_event_id=:event,first_login_completed_at=:at
                WHERE tenant_id=:tenant AND account_id=:user AND request_id IN (:ids) AND status='REGISTERED'
                  AND hold_reason IS NULL AND first_login_event_id IS NULL
                """)
                .param("event", event)
                .param("at", Timestamp.from(at))
                .param("tenant", tenant)
                .param("user", user)
                .param("ids", ids)
                .update();
        if (count != ids.size()) throw ACC_TEMPORARY_UNAVAILABLE.failure();
    }
}
