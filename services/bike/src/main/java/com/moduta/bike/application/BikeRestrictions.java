package com.moduta.bike.application;

import com.moduta.bike.application.port.BikeAssetEvents;
import com.moduta.bike.domain.*;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-BIK-04 정비 처리와 F-BIK-06 점검·단말 확인 사유 적용. */
@Component
@RequiredArgsConstructor
class BikeRestrictions {
    final JdbcClient db;
    final BusinessNumbers numbers;
    final BikeAssetEvents events;
    final DeploymentNames names;
    final Outbox outbox;
    final JsonMapper json;
    final DeviceChanges changes;

    String id() {
        return numbers.nextUuid().toString();
    }

    String region() {
        return names.tenantId().orElseThrow().value();
    }

    void publish(String bike, String no, OffsetDateTime now) {
        db.sql("""
 update bike set operation_status=case
 when exists(select from bike_reason where bike_id=? and reason_state='ACTIVE' and reason_type<>'LTE_FAULT') then 'INSPECTION'
 when exists(select from bike_reason where bike_id=? and reason_state='ACTIVE') then 'DEVICE_CHECK'
 else 'ACTIVE' end where bike_id=?
 """).params(bike, bike, bike).update();
        changes.changed(no, now);
    }

    void cleared(String submission, String no, OffsetDateTime submitted) {
        var data = json.createObjectNode().put("bikeNo", no).put("submittedAt", submitted.toString());
        var event = outbox.add(OutboxEvent.of(
                new EventType<JsonNode>("EV-BIK-03", 1, JsonNode.class), "breakdown-report-cleared", no, data));
        db.sql(
                        "update repair_submission set cleared_event_id=?,next_clear_at=submitted_at+interval '10 minutes' where submission_id=?")
                .params(event, submission)
                .update();
    }

    void alert(String type, String ref, @Nullable String reason, long seq, boolean missing) {
        String key = reason == null ? ref : ref + ":" + reason + ":" + seq;
        db.sql("select pg_advisory_xact_lock(hashtext(?))")
                .param(type + ":" + key)
                .query((r, i) -> true)
                .single();
        if (db.sql("select exists(select from ops_alert where alert_type=? and source_key=?)")
                .params(type, key)
                .query(Boolean.class)
                .single()) return;
        String cause = id();
        var now = changes.now();
        var data = json.createObjectNode()
                .put("alertType", "BIK_" + type)
                .put("target", "ROOT")
                .put("occurredAt", now.toString())
                .put("validUntil", now.plusHours(24).toString())
                .put("priority", "URGENT")
                .put("causeId", cause)
                .put("businessId", ref);
        var params = data.putObject("params").put("tenantId", region());
        if (reason != null) params.put("reasonType", reason).put("requestSeq", seq);
        var event = outbox.add(OutboxEvent.of(
                new EventType<JsonNode>("EV-COM-01", 1, JsonNode.class), "ops-alert-requested", cause, data));
        db.sql("insert into ops_alert(alert_id,alert_type,source_key,invalid_seq,outbox_event_id) values(?,?,?,?,?)")
                .param(cause)
                .param(type)
                .param(key)
                .param(missing ? seq : null)
                .param(event)
                .update();
    }
}
