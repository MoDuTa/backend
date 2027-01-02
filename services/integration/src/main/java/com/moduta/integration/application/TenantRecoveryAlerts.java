package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ITG-15 같은 지역·작업·단계·분류의 무응답 경보는 최초 한 번만 요청한다. */
@Component
@RequiredArgsConstructor
class TenantRecoveryAlerts {
    private static final EventType<Alert> EVENT = new EventType<>("EV-COM-01", 1, Alert.class);
    private static final String ERROR = "ITG_STATE_UNAVAILABLE";
    private final Outbox outbox;
    private final JdbcClient db;
    private final BusinessNumbers ids;

    record Alert(
            String alertType,
            String target,
            String priority,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil,
            String causeId,
            String businessId,
            Map<String, String> params) {}

    void exhausted(TenantRecoveryQueue.Claim claim) {
        request("EXHAUSTED", claim.id(), claim.step(), ERROR);
    }

    void exhausted(String work, String step, String error) {
        request("EXHAUSTED", work, step, error);
    }

    void asset(String job, String stage, boolean stalled) {
        request(
                stalled ? "STALLED" : "EXHAUSTED",
                job,
                stage,
                stalled ? "ITG_ASSET_STALLED" : "ITG_ASSET_REPLY_MISSING");
    }

    private void request(String kind, String work, String step, String error) {
        String cause = ids.nextUuid().toString();
        db.sql("""
                insert into alert_request(cause_id,kind,work_ref,step_code,error_class,occurred_at,requested_at,valid_until)
                values(?,?,?,?,?,statement_timestamp(),statement_timestamp(),statement_timestamp()+interval '24 hours')
                on conflict (kind,work_ref,step_code,error_class) where kind in ('STALLED','EXHAUSTED') do nothing
                returning requested_at
                """)
                .params(cause, kind, work, step, error)
                .query(OffsetDateTime.class)
                .optional()
                .ifPresent(time -> {
                    var at = time.withOffsetSameInstant(ZoneOffset.ofHours(9));
                    var alert = new Alert(
                            kind.equals("STALLED") ? "ITG_ASSET_STALLED" : "ITG_RETRY_EXHAUSTED",
                            "ROOT",
                            "URGENT",
                            at,
                            at.plusHours(24),
                            cause,
                            work,
                            Map.of("errorClass", error));
                    outbox.add(OutboxEvent.of(EVENT, "ops-alert-requested", cause, alert)
                            .withOccurredAt(at.toInstant()));
                });
    }
}
