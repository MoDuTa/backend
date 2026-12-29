package com.moduta.station.application.station;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.station.application.beacon.RecoverInspections;
import com.moduta.station.application.port.EventOutbox;
import com.moduta.station.domain.station.Station;
import com.moduta.station.domain.station.StationInfo;
import com.moduta.station.domain.station.StationWriteRepository;
import com.moduta.station.domain.station.StationWriteRepository.Registration;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-02·03 대여소의 한 버전에 이력과 EV-STN-01을 같은 시각으로 남긴다. */
@Component
@RequiredArgsConstructor
class StationChangeLog {
    private final StationWriteRepository writes;
    private final EventOutbox outbox;
    private final DeploymentNames names;
    private final JsonMapper json;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    record State(String status, StationInfo info) {
        static State of(Station station) {
            return new State(station.getStatus(), station.getInfo());
        }
    }

    private record Changed(
            String tenantId,
            String stationId,
            long stationVersion,
            String stationName,
            String changedAt,
            String districtCode,
            String adminDongCode,
            BigDecimal latitude,
            BigDecimal longitude,
            int rackCount,
            String status,
            List<String> beaconIds) {}

    void imported(Station station, String job) {
        var now = timestamp();
        writes.create(station, now);
        writes.recordChange(
                station,
                "IMPORT",
                job,
                "대여소 일괄 등록",
                now,
                json.writeValueAsString(Map.of("after", State.of(station))),
                null);
        enqueue(station, now, "station-changed-bulk");
        events.publishEvent(new RecoverInspections.Registered(station.getStationId()));
    }

    void register(Station station, Registration request) {
        OffsetDateTime now = timestamp();
        writes.create(station, now);
        writes.recordChange(
                station,
                "ADMIN",
                request.actor(),
                "관리자 직접 등록",
                now,
                json.writeValueAsString(Map.of("after", State.of(station))),
                request);
        enqueue(station, now, "station-changed");
        events.publishEvent(new RecoverInspections.Registered(station.getStationId()));
    }

    void update(Station station, State before, String actor, String reason, boolean sameSite, @Nullable Long pausedNo) {
        OffsetDateTime now = timestamp();
        var fields = json.createObjectNode();
        fields.set("before", json.valueToTree(before));
        fields.set("after", json.valueToTree(State.of(station)));
        if (sameSite) fields.put("confirmedSameSite", true);
        if (pausedNo != null) {
            fields.put("emergencyPause", true);
            fields.put("appliedNo", pausedNo.longValue());
        }
        writes.recordChange(station, "ADMIN", actor, reason, now, json.writeValueAsString(fields), null);
        enqueue(station, now, "station-changed");
    }

    private OffsetDateTime timestamp() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.ofHours(9));
    }

    void beacons(Station station, String jobId, List<String> before, OffsetDateTime at) {
        writes.recordChange(
                station,
                "IMPORT",
                jobId,
                "비콘 설치·철거",
                at,
                json.writeValueAsString(Map.of(
                        "previousBeaconIds", before, "beaconIds", writes.installedBeacons(station.getStationId()))),
                null);
        enqueue(station, at, "station-changed-bulk");
    }

    private void enqueue(Station station, OffsetDateTime now, String topic) {
        StationInfo info = station.getInfo();
        String id = station.getStationId();
        var payload = new Changed(
                names.tenantId().orElseThrow().value(),
                id,
                station.getStationVersion(),
                info.stationName(),
                now.format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                info.districtCode(),
                info.adminDongCode(),
                info.latitude(),
                info.longitude(),
                info.rackCount(),
                station.getStatus(),
                writes.installedBeacons(id));
        outbox.append("EV-STN-01", names.topic(topic), id, payload, now.toInstant());
    }
}
