package com.moduta.station.domain.beacon;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-04 지점 페이지를 먼저 확정하고 해당 지점들의 장치와 점검을 각각 한 번에 읽는다. */
@Repository
@RequiredArgsConstructor
public class BeaconReadRepository {
    private final JdbcClient jdbc;

    public record Site(String stationId, String stationName, BigDecimal latitude, BigDecimal longitude) {}

    public record Device(String stationId, String beaconId, OffsetDateTime installedAt) {}

    public record Inspection(
            String stationId,
            String inspectionId,
            LocalDate inspectionDate,
            String issueType,
            int caseCount,
            OffsetDateTime receivedAt,
            String status) {
        public String summary() {
            return inspectionDate + " · 최근 1시간 " + ("NO_BEACON".equals(issueType) ? "비콘 없는 임시잠금" : "비콘 확인 불가") + " "
                    + caseCount + "건";
        }
    }

    public record Result(
            String inspectionId,
            String status,
            @Nullable String resolution,
            @Nullable OffsetDateTime closedAt) {}

    public record View(
            String stationId,
            String stationName,
            BigDecimal latitude,
            BigDecimal longitude,
            List<Device> beacons,
            List<Inspection> openInspections) {}

    public record Detail(View site, @Nullable Result selectedInspection) {}

    public record Page(List<View> items, @Nullable String nextCursor, int size) {}

    public List<Site> sites(@Nullable String after, int size) {
        return jdbc.sql(
                        "select station_id, station_name, latitude, longitude from station where station_id > :after order by station_id limit :size")
                .param("after", after == null ? "" : after)
                .param("size", size)
                .query(Site.class)
                .list();
    }

    public Optional<Site> find(String id) {
        return jdbc.sql("select station_id,station_name,latitude,longitude from station where station_id=:id")
                .param("id", id)
                .query(Site.class)
                .optional();
    }

    public List<View> load(List<Site> sites) {
        if (sites.isEmpty()) return List.of();
        var ids = sites.stream().map(Site::stationId).toList();
        var devices = jdbc.sql("""
 select station_id, beacon_id, installed_at from beacon
 where station_id in (:ids) and removed_at is null order by station_id, beacon_id
 """).param("ids", ids).query(Device.class).list().stream()
                .collect(Collectors.groupingBy(Device::stationId));
        var inspections = jdbc.sql("""
 select station_id, inspection_id, inspection_date, issue_type, case_count, received_at, status
 from beacon_inspection where station_id in (:ids) and status='OPEN'
 order by station_id, received_at, inspection_id
 """).param("ids", ids).query(Inspection.class).list().stream()
                .collect(Collectors.groupingBy(Inspection::stationId));
        return sites.stream()
                .map(s -> new View(
                        s.stationId(),
                        s.stationName(),
                        s.latitude(),
                        s.longitude(),
                        devices.getOrDefault(s.stationId(), List.of()),
                        inspections.getOrDefault(s.stationId(), List.of())))
                .toList();
    }

    public Optional<Result> selected(String site, String id) {
        return jdbc.sql(
                        "select inspection_id,status,resolution,closed_at from beacon_inspection where station_id=:site and inspection_id=:id")
                .param("site", site)
                .param("id", id)
                .query(Result.class)
                .optional();
    }
}
