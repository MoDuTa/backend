package com.moduta.bike.application;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** F-BIK-09 입고 판정과 정비 작업 생성 */
@org.springframework.stereotype.Service
@RequiredArgsConstructor
public class ReceiveCenterIntake {
    public record Alert(
            String alertType,
            String target,
            String occurredAt,
            String validUntil,
            String priority,
            String causeId,
            String businessId,
            Map<String, String> params) {}

    private static final EventType<Alert> ALERT = new EventType<>("EV-COM-01", 1, Alert.class);
    private final Outbox outbox;
    private final BusinessNumbers numbers;
    private final DatabaseTime dbTime;
    private final JdbcClient jdbc;
    private final DeploymentNames names;
    private final TenantBikeRepository tenant;

    @org.springframework.transaction.annotation.Transactional
    public void execute(EventEnvelope event, JsonNode data) {
        String region = names.tenantId().orElseThrow().value();
        if (!region.equals(event.tenantId())) {
            alert(event, region);
            return;
        }
        String no = data.path("bikeNo").asString("");
        String intake = data.path("intakeId").asString("");
        String center = data.path("centerId").asString("");
        OffsetDateTime time;
        try {
            BikeNumber.requireRequestKey(intake);
            BikeNumber.requireRequestKey(center);
            time = OffsetDateTime.parse(data.path("completedAt").asString("")).truncatedTo(ChronoUnit.MICROS);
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
    }

    private void alert(EventEnvelope event, String region) {
        String id = event.payload().path("intakeId").asString("");
        // 경보 저장과 발행에는 형식을 확인한 입고 번호 또는 봉투의 이벤트 번호만 사용한다.
        String businessId = BikeNumber.isRequestKey(id) ? id : event.eventId().toString();
        // 다른 지자체의 통지가 같은 번호의 관할 지역 충돌 경보를 막지 않도록 저장 키만 분리한다.
        String key = region.equals(event.tenantId()) ? businessId : "FOREIGN:" + businessId;
        jdbc.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param("BAD_INTAKE:" + key)
                .query((r, i) -> true)
                .single();
        if (jdbc.sql("select exists(select 1 from ops_alert where alert_type='BAD_INTAKE' and source_key=?)")
                .param(key)
                .query(Boolean.class)
                .single()) return;
        String cause = numbers.nextUuid().toString();
        var now = dbTime.now().atOffset(java.time.ZoneOffset.ofHours(9));
        var alert = new Alert(
                "BIK_BAD_INTAKE",
                "ROOT",
                now.toString(),
                now.plusHours(24).toString(),
                "URGENT",
                cause,
                businessId,
                Map.of("tenantId", region));
        var eventId = outbox.add(OutboxEvent.of(ALERT, "ops-alert-requested", cause, alert));
        jdbc.sql("insert into ops_alert(alert_id,alert_type,source_key,outbox_event_id) values(?,'BAD_INTAKE',?,?)")
                .params(cause, key, eventId)
                .update();
    }
}
