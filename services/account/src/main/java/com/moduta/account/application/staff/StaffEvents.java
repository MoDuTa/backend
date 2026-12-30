package com.moduta.account.application.staff;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-11~16 관리자·배송기사 계정 관리. 감사 기록과 계정 상태를 확정한 트랜잭션에서 발행한다. */
@Component
@RequiredArgsConstructor
public class StaffEvents {
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final com.moduta.account.domain.PersonalData data;
    private final Clock clock;

    record Audit(
            String auditId,
            String action,
            String actorType,
            String actorId,
            @Nullable String actorRole,
            @Nullable String targetAccountId,
            @Nullable String tenantId,
            String result,
            @Nullable String reason,
            @Nullable String requestId) {
        @Override
        public String toString() {
            return "Audit[" + action + "]";
        }
    }

    record Billing(String accountId, String status, long stateVersion, java.time.OffsetDateTime changedAt) {}

    public record Driver(
            String driverId,
            String tenantId,
            String name,
            String phone,
            String accountStatus,
            @Nullable String stopRequestId,
            @Nullable String lastResumedStopRequestId,
            long accountVersion) {
        @Override
        public String toString() {
            return "Driver[redacted]";
        }
    }

    public void lookup(StaffActor actor, @Nullable String targetId, @Nullable String tenantId) {
        audit(actor, targetId, tenantId, "STAFF_LOOKUP", null, clock.instant());
    }

    public void issued(StaffActor actor, String targetId, String role, @Nullable String tenantId, Instant now) {
        changed(actor, targetId, role, tenantId, "ACCOUNT_ISSUED", now);
    }

    void audit(
            StaffActor actor,
            @Nullable String targetId,
            @Nullable String tenant,
            String action,
            @Nullable String reason,
            Instant now) {
        var audit = new Audit(
                numbers.next(),
                action,
                "USER",
                actor.id(),
                actor.role(),
                targetId,
                tenant,
                "SUCCESS",
                reason,
                LogContext.requestId());
        publish(audit, tenant, now);
    }

    void userLookup(StaffActor actor, boolean success, Instant now) {
        publish(
                new Audit(
                        numbers.next(),
                        "USER_LOOKUP",
                        "USER",
                        actor.id(),
                        actor.role(),
                        null,
                        actor.tenantId(),
                        success ? "SUCCESS" : "REJECTED",
                        null,
                        LogContext.requestId()),
                actor.tenantId(),
                now);
    }

    void driverStopped(String actor, String id, String tenant, Instant now) {
        publish(
                new Audit(
                        numbers.next(),
                        "ACCOUNT_STOPPED",
                        "USER",
                        actor,
                        "TENANT_MASTER",
                        id,
                        tenant,
                        "SUCCESS",
                        null,
                        LogContext.requestId()),
                tenant,
                now);
        driver(id, tenant, now);
    }

    void terminated(String id, String role, String tenant, Instant now) {
        publish(
                new Audit(
                        numbers.next(),
                        "TENANT_END_APPLIED",
                        "SYSTEM",
                        "central.account",
                        null,
                        id,
                        tenant,
                        "SUCCESS",
                        null,
                        LogContext.requestId()),
                tenant,
                now);
        if ("DRIVER".equals(role)) driver(id, tenant, now);
    }

    private void publish(Audit audit, @Nullable String tenant, Instant now) {
        var event = OutboxEvent.of(
                        new EventType<>("EV-ACC-06", 1, Audit.class), "audit-recorded", audit.auditId(), audit)
                .withOccurredAt(now);
        if (tenant != null) event = event.withTenant(new TenantId(tenant));
        outbox.add(event);
    }

    public void changed(StaffActor actor, String id, String role, @Nullable String tenant, String action, Instant now) {
        audit(actor, id, tenant, action, null, now);
        if (role.equals("BILLING_OPERATOR")) {
            var billing = jdbc.sql(
                            "SELECT status,state_version FROM account WHERE account_id=? AND tenant_id IS NULL AND role_code='BILLING_OPERATOR'")
                    .param(id)
                    .query((r, n) -> new Billing(
                            id, r.getString(1), r.getLong(2), now.atOffset(java.time.ZoneOffset.ofHours(9))))
                    .single();
            outbox.add(OutboxEvent.of(
                            new EventType<>("EV-ACC-08", 1, Billing.class),
                            "billing-operator-status-changed",
                            id,
                            billing)
                    .withOccurredAt(now));
        } else if (role.equals("DRIVER")) {
            driver(id, Objects.requireNonNull(tenant), now);
        }
    }

    Driver snapshot(String id, String tenant) {
        // 재개 후 이어진 정보 변경에도 마지막으로 해제한 번호가 있어야 역순 도착 시 잠금이 남지 않는다.
        return jdbc.sql("""
            SELECT a.status, a.state_version,
              (SELECT s.stop_id FROM driver_stop_request s WHERE s.driver_id=a.account_id AND s.tenant_id=a.tenant_id
                AND s.resumed_at IS NULL AND (s.status='PENDING' OR (s.status='CONFIRMED' AND a.stop_reason='ADMIN'))),
              (SELECT s.stop_id FROM driver_stop_request s WHERE s.driver_id=a.account_id AND s.tenant_id=a.tenant_id
                AND s.resume_version IS NOT NULL ORDER BY s.resume_version DESC LIMIT 1),
              c.contact_id,c.name_cipher,c.phone_cipher
            """ + StaffRow.FROM + """
            WHERE a.account_id=? AND a.tenant_id=? AND a.role_code='DRIVER'
            """)
                .params(id, tenant)
                .query((r, n) -> new Driver(
                        id,
                        tenant,
                        StaffRow.name(r, data),
                        data.open(
                                "staff_contact", r.getString("contact_id"), "phone_cipher", r.getBytes("phone_cipher")),
                        r.getString(1),
                        r.getString(3),
                        r.getString(4),
                        r.getLong(2)))
                .optional()
                .orElseThrow(com.moduta.account.domain.AccountError.ACC_DRIVER_NOT_FOUND::failure);
    }

    void driver(String id, String tenant, Instant now) {
        var snapshot = snapshot(id, tenant);
        outbox.add(OutboxEvent.of(new EventType<>("EV-ACC-05", 1, Driver.class), "driver-status-changed", id, snapshot)
                .withOccurredAt(now)
                .withTenant(new TenantId(tenant)));
    }
}
