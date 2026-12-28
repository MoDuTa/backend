package com.moduta.bike.infra.event;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Component
@RequiredArgsConstructor
public class CenterIntakeListener {
    public record Alert(
            String alertType,
            String target,
            Instant occurredAt,
            Instant validUntil,
            String priority,
            String causeId,
            String businessId,
            Map<String, String> params) {}

    private static final EventType<JsonNode> TYPE = new EventType<>("EV-FOP-02", 1, JsonNode.class);
    private static final EventType<Alert> ALERT = new EventType<>("EV-COM-01", 1, Alert.class);
    private final Outbox outbox;
    private final BusinessNumbers numbers;
    private final DatabaseTime dbTime;
    private final TransactionTemplate transaction;
    private final EventProcessor events;
    private final JdbcClient jdbc;
    private final DeploymentNames names;
    private final TenantBikeRepository tenant;

    @KafkaListener(
            topics = "#{@regionTopics.of('field-ops','center-intake-completed')}",
            groupId = "#{@deploymentNames.consumerGroup()}")
    public void handle(EventEnvelope event) {
        String region = names.tenantId().orElseThrow().value();
        if (!event.is(TYPE) || event.schemaVersion() != 1) throw new IllegalArgumentException("입고 통지 형식");
        if (!region.equals(event.tenantId())) {
            transaction.executeWithoutResult(s -> alert(event, region));
            return;
        }
        events.process(event, TYPE, data -> {
            String no = data.path("bikeNo").asString("");
            String intake = data.path("intakeId").asString("");
            String center = data.path("centerId").asString("");
            OffsetDateTime time;
            try {
                BikeNumber.requireRequestKey(intake);
                BikeNumber.requireRequestKey(center);
                time = OffsetDateTime.parse(data.path("completedAt").asString(""))
                        .truncatedTo(ChronoUnit.MICROS);
            } catch (java.time.DateTimeException | com.moduta.common.core.error.BusinessException ex) {
                alert(event, region);
                return;
            }
            if (!region.equals(data.path("tenantId").asString("")) || !BikeNumber.isLocalNumber(no, region)) {
                alert(event, region);
                return;
            }
            tenant.lockForRegistration();
            boolean ended = tenant.blocked();
            jdbc.sql("""
 insert into repair_task(intake_id,bike_id,center_id,received_at,evidence_closed_at,handover_ref)
 select :id,b.bike_id,c.center_id,:received,case when :closed then clock_timestamp() end,case when :closed then :id end
 from bike b cross join maintenance_center c where b.bike_no=:bike and c.center_id=:center
 on conflict (intake_id) do nothing
 """)
                    .param("id", intake)
                    .param("bike", no)
                    .param("center", center)
                    .param("received", time)
                    .param("closed", ended)
                    .update();
            boolean same = jdbc.sql("""
 select b.bike_no=? and t.center_id=? and t.received_at=? from repair_task t join bike b using(bike_id) where intake_id=?
 """)
                    .params(no, center, time, intake)
                    .query(Boolean.class)
                    .optional()
                    .orElse(false);
            if (!same) alert(event, region);
        });
    }

    private void alert(EventEnvelope event, String region) {
        String id = event.payload().path("intakeId").asString("");
        String key = id.isBlank() || id.length() > 40 ? event.eventId().toString() : id;
        jdbc.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param("BAD_INTAKE:" + key)
                .query((r, i) -> true)
                .single();
        if (jdbc.sql("select exists(select 1 from ops_alert where alert_type='BAD_INTAKE' and source_key=?)")
                .param(key)
                .query(Boolean.class)
                .single()) return;
        String cause = numbers.nextUuid().toString();
        var now = dbTime.now();
        var alert = new Alert(
                "BIK_BAD_INTAKE",
                "ROOT",
                now,
                now.plus(24, ChronoUnit.HOURS),
                "URGENT",
                cause,
                key,
                Map.of("tenantId", region));
        var eventId = outbox.add(OutboxEvent.of(ALERT, "ops-alert-requested", cause, alert));
        jdbc.sql("insert into ops_alert(alert_id,alert_type,source_key,outbox_event_id) values(?,'BAD_INTAKE',?,?)")
                .params(cause, key, eventId)
                .update();
    }
}
