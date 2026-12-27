package com.moduta.station.application.station;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.StationErrorCode;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationRepository;
import com.moduta.station.domain.station.StationWriteRepository;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-STN-10 검증된 장치 한 건 또는 한 지점의 전송 묶음을 합친 매핑을 반영한다. */
@Service
@RequiredArgsConstructor
public class ApplyBeaconMapping {
    private final TenantSnapshotRepository snapshots;
    private final StationRepository stations;
    private final StationWriteRepository writes;
    private final StationChangeLog changes;
    private final DeploymentNames names;
    private final Clock clock;
    private final JdbcClient jdbc;

    public enum Action {
        REGISTER,
        INSTALL,
        REMOVE
    }

    public record Row(String beaconId, Action action) {}

    private record Device(String beaconId, @Nullable String stationId, boolean removed) {}

    public enum Outcome {
        UNINSTALLED,
        INSTALLED,
        REMOVED,
        STN_BEACON_REGION_MISMATCH,
        STN_BEACON_UNAVAILABLE,
        STN_MAPPING_TARGET_INVALID,
        STN_MAPPING_STATION_NOT_FOUND,
        STN_LAST_BEACON_REQUIRED,
        STN_WRITE_BLOCKED,
        STN_ROW_HELD
    }

    @Transactional
    public Map<String, Outcome> execute(String jobId, @Nullable String site, List<Row> rows) {
        if (!StationIds.isRequestKey(jobId)
                || rows.isEmpty()
                || (site == null && rows.size() != 1)
                || rows.stream().anyMatch(r -> (site == null) != (r.action() == Action.REGISTER))
                || rows.stream().map(Row::beaconId).distinct().count() != rows.size())
            throw new BusinessException(StationErrorCode.STN_INVALID_INPUT);
        var locked = snapshots.lockStatus();
        var state = locked.snapshot().current();
        if (state != null && "ENDED".equals(state.status())) return reject(rows, Outcome.STN_WRITE_BLOCKED);
        if (state == null || locked.needsReconciliation()) return reject(rows, Outcome.STN_ROW_HELD);
        String local = names.tenantId().orElseThrow().value();
        if (site == null) return register(rows.getFirst().beaconId(), local);
        if (!StationIds.isLocal(site, local)) return reject(rows, Outcome.STN_MAPPING_TARGET_INVALID);
        var target = stations.lock(site);
        if (target.isEmpty()) return reject(rows, Outcome.STN_MAPPING_STATION_NOT_FOUND);
        var station = target.get();
        var before = writes.installedBeacons(site);
        Map<String, Outcome> results = new LinkedHashMap<>();
        List<Row> edits = new ArrayList<>();
        for (Row row : rows.stream().sorted(Comparator.comparing(Row::beaconId)).toList()) {
            String id = row.beaconId();
            var device = device(id);
            if (row.action() == Action.INSTALL && "CLOSED".equals(station.getStatus())) {
                results.put(id, Outcome.STN_MAPPING_TARGET_INVALID);
            } else if (device == null
                    || device.removed()
                    || (device.stationId() != null && !site.equals(device.stationId()))
                    || (row.action() == Action.REMOVE && device.stationId() == null)) {
                results.put(id, Outcome.STN_BEACON_UNAVAILABLE);
            } else if (row.action() == Action.INSTALL && site.equals(device.stationId())) {
                results.put(id, Outcome.INSTALLED);
            } else {
                edits.add(row);
                results.put(id, row.action() == Action.INSTALL ? Outcome.INSTALLED : Outcome.REMOVED);
            }
        }
        if (edits.isEmpty()) return results;
        long added = edits.stream().filter(r -> r.action() == Action.INSTALL).count();
        long removed = edits.size() - added;
        if (("OPERATING".equals(station.getStatus()) || "PAUSED".equals(station.getStatus()))
                && before.size() + added - removed < 1) {
            // 이미 실패한 행은 원래 사유를 남기고, 마지막 비콘 보호로 취소된 철거만 바꾼다.
            for (Row edit : edits) results.put(edit.beaconId(), Outcome.STN_LAST_BEACON_REQUIRED);
            return results;
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.ofHours(9));
        for (Row row : edits) {
            if (row.action() == Action.INSTALL)
                jdbc.sql("update beacon set station_id=:site,installed_at=:now where beacon_id=:id")
                        .param("site", site)
                        .param("now", now)
                        .param("id", row.beaconId())
                        .update();
            else
                jdbc.sql("update beacon set removed_at=greatest(installed_at,:now) where beacon_id=:id")
                        .param("now", now)
                        .param("id", row.beaconId())
                        .update();
        }
        if (added > 0)
            jdbc.sql("""
 update beacon_inspection set status='CLOSED',resolution='REPLACED',closed_by=:job,closed_at=greatest(received_at,:now)
 where station_id=:site and status='OPEN'
 """)
                    .param("job", jobId)
                    .param("now", now)
                    .param("site", site)
                    .update();
        station.changeBeacons(added > 0);
        changes.beacons(station, jobId, before, now);
        return results;
    }

    private @Nullable Device device(String id) {
        return jdbc.sql(
                        "select beacon_id, station_id, removed_at is not null as removed from beacon where beacon_id=:id for update")
                .param("id", id)
                .query(Device.class)
                .optional()
                .orElse(null);
    }

    private Map<String, Outcome> register(String id, String local) {
        if (!id.startsWith(local + "-") || id.length() > 40 || !id.matches("[0-9]{3}-\\S+"))
            return Map.of(id, Outcome.STN_BEACON_REGION_MISMATCH);
        jdbc.sql("insert into beacon(beacon_id) values(:id) on conflict do nothing")
                .param("id", id)
                .update();
        var d = Objects.requireNonNull(device(id));
        return Map.of(
                id, d.removed() ? Outcome.REMOVED : d.stationId() == null ? Outcome.UNINSTALLED : Outcome.INSTALLED);
    }

    private static Map<String, Outcome> reject(List<Row> rows, Outcome reason) {
        var result = new LinkedHashMap<String, Outcome>();
        for (Row r : rows) result.put(r.beaconId(), reason);
        return result;
    }
}
