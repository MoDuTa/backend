package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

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

/** F-ACC-32 시민 전화번호 변경 A3. 첫 로그인 전 계정의 이관 건을 전부 대조한 뒤에만 소유자를 바꾼다. */
@Component
@RequiredArgsConstructor
class PhoneHandover {
    private final JdbcClient jdbc;
    private final CloseMigration close;
    private final FirstLoginRegistrations registrations;
    private final Outbox outbox;

    record Expired(String tenant, String source) {}

    record Plan(
            Set<Expired> expired,
            Map<String, List<String>> requests,
            @Nullable Long nameKey,
            @Nullable Long birthKey) {
        static Plan empty() {
            return new Plan(Set.of(), Map.of(), null, null);
        }
    }

    void lock(String previous) {
        jdbc.sql("SELECT source_id FROM migration_source WHERE account_id=? ORDER BY tenant_id,source_id FOR UPDATE")
                .param(previous)
                .query(String.class)
                .list();
        jdbc.sql("""
            SELECT request_id FROM migration_request WHERE account_id=? ORDER BY tenant_id,source_id,request_id FOR UPDATE
            """).param(previous).query(String.class).list();
        jdbc.sql("""
            SELECT tenant_id FROM tenant_followup WHERE tenant_id IN
              (SELECT tenant_id FROM migration_request WHERE account_id=? AND status<>'CLOSED')
            ORDER BY tenant_id FOR SHARE
            """).param(previous).query(String.class).list();
    }

    Plan prepare(String previous, Instant at) {
        record Item(
                String tenant,
                String source,
                String request,
                boolean expired,
                boolean eligible,
                @Nullable Long name,
                @Nullable Long birth) {}
        var rows = jdbc.sql("""
            SELECT r.tenant_id,r.source_id,r.request_id,migration_deadline(f.service_opened_at,s.retention_years)<=?,
              r.status='REGISTERED' AND r.hold_reason IS NULL AND r.first_login_event_id IS NULL
              AND s.account_id=r.account_id AND NOT s.is_closed AND s.retention_years IS NOT NULL
              AND f.tenant_id IS NOT NULL AND f.ended_at IS NULL AND m.result='CLEAR',
              m.identity_key_version,m.birth_date_key_version
            FROM migration_request r LEFT JOIN migration_source s USING(tenant_id,source_id)
            LEFT JOIN tenant_followup f ON f.tenant_id=r.tenant_id
            LEFT JOIN LATERAL registration_match(r) m ON true
            WHERE r.account_id=? AND r.status<>'CLOSED' ORDER BY r.tenant_id,r.source_id,r.request_id
            """)
                .params(Timestamp.from(at), previous)
                .query((r, n) -> new Item(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getBoolean(4),
                        r.getBoolean(5),
                        r.getObject(6, Long.class),
                        r.getObject(7, Long.class)))
                .list();
        var requests = new LinkedHashMap<String, List<String>>();
        var expired = new LinkedHashSet<Expired>();
        Long name = null, birth = null;
        for (var row : rows) {
            if (row.expired()) {
                expired.add(new Expired(row.tenant(), row.source()));
                continue;
            }
            if (!row.eligible()) throw ACC_PHONE_UNAVAILABLE.failure();
            name = version(name, row.name());
            birth = version(birth, row.birth());
            requests.computeIfAbsent(row.tenant(), k -> new ArrayList<>()).add(row.request());
        }
        if (jdbc.sql("""
            UPDATE citizen_profile SET phone_key=NULL,phone_key_version=NULL,phone_cipher=NULL,verified_at=NULL,
              phone_detached_at=?,identity_key=NULL,identity_key_version=NULL,identity_key_source=NULL,
              birth_date_key=NULL,birth_date_key_version=NULL WHERE account_id=? AND phone_key IS NOT NULL
            """).params(Timestamp.from(at), previous).update() != 1) throw ACC_PHONE_UNAVAILABLE.failure();
        return new Plan(expired, requests, name, birth);
    }

    private static @Nullable Long version(@Nullable Long selected, @Nullable Long next) {
        if (next == null) return selected;
        if (selected != null && !selected.equals(next)) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        return next;
    }

    void transfer(String previous, String user, Plan plan, FirstLoginProofs.Identity identity, Instant at) {
        for (var row : plan.expired()) close.expireForTransfer(row.tenant(), row.source(), previous, at);
        if (jdbc.sql("""
            SELECT EXISTS(SELECT FROM migration_request r LEFT JOIN LATERAL registration_match(r) m ON true
              JOIN citizen_profile p ON p.account_id=?
              WHERE r.account_id=? AND r.status='REGISTERED' AND migration_identity_result(p,m)<>'MATCH')
            """).params(user, previous).query(Boolean.class).single()) throw ACC_PHONE_UNAVAILABLE.failure();
        jdbc.sql("""
            UPDATE migration_source SET account_id=? WHERE account_id=? AND NOT is_closed
            """).params(user, previous).update();
        plan.requests().forEach((tenant, ids) -> {
            var event = outbox.add(OutboxEvent.of(
                            new EventType<>("EV-ACC-12", 1, MigrationLinks.Completion.class),
                            "first-login-completed-region-" + tenant,
                            tenant + ":" + user,
                            new MigrationLinks.Completion(user, at, ids, previous))
                    .withTenant(new TenantId(tenant))
                    .withOccurredAt(at));
            // 원요청과 이를 참조하는 요청은 같은 문장에서 옮겨야 복합 외래 키가 유지된다.
            if (jdbc.sql("""
                UPDATE migration_request SET account_id=:user,first_login_event_id=:event,first_login_completed_at=:at
                WHERE tenant_id=:tenant AND account_id=:old AND request_id IN (:ids)
                  AND status='REGISTERED' AND hold_reason IS NULL AND first_login_event_id IS NULL
                """)
                            .param("user", user)
                            .param("event", event)
                            .param("at", Timestamp.from(at))
                            .param("tenant", tenant)
                            .param("old", previous)
                            .param("ids", ids)
                            .update()
                    != ids.size()) throw ACC_PHONE_UNAVAILABLE.failure();
        });
        jdbc.sql("UPDATE migration_request SET account_id=NULL WHERE account_id=? AND status='CLOSED'")
                .param(previous)
                .update();
        jdbc.sql("UPDATE migration_source SET account_id=NULL WHERE account_id=? AND is_closed")
                .param(previous)
                .update();
        close.deletePendingAccount(previous, at);
        if (!plan.requests().isEmpty()) registrations.profile(user, identity, at, true);
    }
}
