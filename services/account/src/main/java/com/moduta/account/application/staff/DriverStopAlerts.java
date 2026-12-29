package com.moduta.account.application.staff;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** F-ACC-25 배송기사 계정 중지 결과 재확인. 요청 잠금 안에서 수동 이관이나 뒤늦은 거절을 한 번만 알린다. */
@Component
@RequiredArgsConstructor
class DriverStopAlerts {
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final ObjectMapper json;
    private final Outbox outbox;

    record Rejection(
            String driverId, String rejectReason, @Nullable Integer loadCount) {}

    record Notice(
            String alertType,
            List<String> targetRoles,
            String targetTenantId,
            String requesterId,
            Instant occurredAt,
            Instant validUntil,
            String priority,
            String causeId,
            String businessId,
            Rejection params) {}

    void rejected(DriverStopCheck.Attempt a, String actor, String reason, @Nullable Integer count, Instant now) {
        var payload = new Notice(
                "ACC_DRIVER_STOP_REJECTED_LATE",
                List.of("TENANT_MASTER"),
                a.tenant(),
                actor,
                now,
                now.plusSeconds(86400),
                "NORMAL",
                a.id(),
                a.id(),
                new Rejection(a.driver(), reason, count));
        outbox.add(OutboxEvent.of(new EventType<>("EV-ACC-09", 1, Notice.class), "alert-requested", a.id(), payload)
                .withTenant(new TenantId(a.tenant()))
                .withOccurredAt(now));
    }

    void handoff(DriverStopCheck.Attempt a, Instant now) {
        var payload = Map.of(
                "alertType",
                "ACC_DRIVER_STOP_UNRESOLVED",
                "target",
                "ROOT",
                "occurredAt",
                now,
                "validUntil",
                now.plusSeconds(86400),
                "priority",
                "URGENT",
                "causeId",
                a.id(),
                "businessId",
                a.id(),
                "params",
                Map.of("tenantId", a.tenant(), "driverId", a.driver(), "checkCount", a.count()));
        jdbc.sql("SELECT handoff_driver_stop(?,?,'central.account.ops-alert-requested',?::jsonb,?)")
                .params(a.id(), numbers.nextUuid(), json.writeValueAsString(payload), numbers.next())
                .query(Boolean.class)
                .single();
    }
}
