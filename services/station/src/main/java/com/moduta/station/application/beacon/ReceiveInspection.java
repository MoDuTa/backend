package com.moduta.station.application.beacon;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.station.application.port.EventOutbox;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationRepository;
import java.time.*;
import java.time.format.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-08 통지에 적힌 날짜로 접수한다. 종료와 동시에 실행돼도 직전 열린 건 판정은 한 번만 한다. */
@Service
@RequiredArgsConstructor
public class ReceiveInspection {
    private final StationRepository stations;
    private final TenantSnapshotRepository tenants;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final BusinessNumbers numbers;
    private final DeploymentNames names;
    private final EventOutbox outbox;
    private final DatabaseTime databaseTime;

    private record Alert(
            String alertType,
            String priority,
            String targetTenantId,
            List<String> targetRoles,
            String targetPermission,
            String businessId,
            String causeId,
            String occurredAt,
            String validUntil,
            Map<String, Object> params) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void execute(String message) {
        JsonNode event = json.readTree(message);
        String eventId = text(event, "eventId");
        if (!StationIds.isRequestKey(eventId)
                || !"EV-RNT-09".equals(text(event, "eventType"))
                || !event.path("schemaVersion").isIntegralNumber()
                || !"1".equals(event.path("schemaVersion").asString()))
            throw new MessageConversionException("EV-RNT-09 봉투 오류");
        UUID id = UUID.fromString(eventId);
        // 이미 마감한 이벤트나 같은 번호로 내용만 바꾼 요청은 원래 지점에 대한 복구 대상이 아니다.
        if (jdbc.sql("""
                select exists(select 1 from deferred_event
                    where event_id=:id and (status<>'PENDING' or event_body<>cast(:body as jsonb)))
                """)
                .param("id", id)
                .param("body", message)
                .query(Boolean.class)
                .single()) return;
        JsonNode payload = event.path("payload");
        String region = text(event, "tenantId"), site = text(payload, "stationId");
        LocalDate date = date(text(payload, "checkDate"));
        String issue = switch (text(payload, "faultKind")) {
            case "NO_BEACON" -> "NO_BEACON";
            case "BEACON_UNKNOWN" -> "UNVERIFIED";
            default -> "";
        };
        String local = names.tenantId().orElseThrow().value();
        var count = payload.path("caseCount");
        var evidence = payload.path("evidence");
        if (!local.equals(region)
                || !StationIds.isLocal(site, local)
                || (payload.has("tenantId") && !local.equals(text(payload, "tenantId")))
                || date == null
                || issue.isEmpty()
                || !count.isIntegralNumber()
                || !count.canConvertToInt()
                || count.asInt() < 1
                || !validEvidence(evidence)) {
            defer(id, region, site, date, message, true, "관할 또는 점검 필수값 오류");
            return;
        }
        if (stations.lock(site).isEmpty()) {
            // 지점이 없을 때만 등록과 같은 잠금 순서로 다시 확인해 등록 직후 보류되는 경합을 막는다.
            var state = tenants.lockStatus().snapshot().current();
            if (stations.lock(site).isEmpty()) {
                boolean ended = state != null && "ENDED".equals(state.status());
                defer(id, region, site, date, message, ended, ended ? "운영 종료 후 미등록 대여소" : "대여소 등록 확인 대기");
                return;
            }
        }
        String inspection = numbers.next();
        var now = databaseTime.now().atOffset(ZoneOffset.ofHours(9));
        var prior = jdbc.sql("""
 insert into beacon_inspection(inspection_id,station_id,inspection_date,issue_type,case_count,evidence,received_at,is_prior_open)
 values(:id,:site,:date,:issue,:count,cast(:evidence as jsonb),:at,
 exists(select 1 from beacon_inspection where station_id=:site and status='OPEN'))
 on conflict (station_id,inspection_date) do nothing returning is_prior_open
 """)
                .param("id", inspection)
                .param("site", site)
                .param("date", date)
                .param("issue", issue)
                .param("count", count.asInt())
                .param("evidence", json.writeValueAsString(Map.of("evidence", evidence)))
                .param("at", now)
                .query(Boolean.class)
                .optional();
        if (prior.isPresent()) {
            var alert = new Alert(
                    "STN_BEACON_INSPECTION_RECEIVED",
                    "NORMAL",
                    local,
                    List.of("TENANT_MASTER", "TENANT_GENERAL"),
                    "F-STN-04",
                    inspection,
                    inspection,
                    now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    now.plusHours(24).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    Map.of("stationId", site, "hadOpenInspection", prior.get()));
            outbox.append("EV-STN-02", names.topic("beacon-inspection-received"), inspection, alert, now.toInstant());
        }
        jdbc.sql("""
 update deferred_event set status=:result,resolved_at=clock_timestamp()
 where event_id=:id and status='PENDING' and event_type='EV-RNT-09'
 """)
                .param("id", id)
                .param("result", prior.isPresent() ? "APPLIED" : "SUPERSEDED")
                .update();
    }

    private void defer(
            UUID id,
            String region,
            String site,
            @Nullable LocalDate day,
            String message,
            boolean terminal,
            String reason) {
        jdbc.sql("""
 insert into deferred_event(event_id,event_type,reported_region,reported_station_id,inspection_date,event_body,failure_reason,status,resolved_at)
 values(:id,'EV-RNT-09',:region,:site,:day,cast(:body as jsonb),:reason,:state,case when :terminal then clock_timestamp() end)
 on conflict(event_id) do update set status=excluded.status,resolved_at=excluded.resolved_at,failure_reason=excluded.failure_reason
 where deferred_event.status='PENDING' and deferred_event.event_type='EV-RNT-09' and excluded.status='UNPROCESSABLE'
 """)
                .param("id", id)
                .param("region", region.isBlank() || region.length() > 10 ? null : region)
                .param("site", site.isBlank() || site.length() > 40 ? null : site)
                .param("day", day)
                .param("body", message)
                .param("reason", reason)
                .param("terminal", terminal)
                .param("state", terminal ? "UNPROCESSABLE" : "PENDING")
                .update();
    }

    private static String text(JsonNode node, String key) {
        return node.path(key).isString() ? node.path(key).asString() : "";
    }

    private static @Nullable LocalDate date(String value) {
        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return null;
        try {
            var d = LocalDate.parse(value);
            return d.getYear() > 0 ? d : null;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static boolean validEvidence(JsonNode evidence) {
        if (!evidence.isArray() || evidence.isEmpty()) return false;
        for (var item : evidence) if (!item.isString() || item.asString().isBlank()) return false;
        return true;
    }
}
