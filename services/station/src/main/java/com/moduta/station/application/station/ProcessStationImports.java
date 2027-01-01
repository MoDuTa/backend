package com.moduta.station.application.station;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.station.domain.StationErrorCode;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import com.moduta.station.domain.station.*;
import com.moduta.station.domain.station.StationImportProcessingRepository;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-05·10 대여소와 비콘 일괄 등록. */
@Service
@RequiredArgsConstructor
public class ProcessStationImports {
    private final StationImportProcessingRepository repository;
    private final com.moduta.station.application.copy.ApplyTenantSnapshot snapshotCheck;
    private final TransactionTemplate tx;
    private final DeploymentNames names;

    private final TenantSnapshotRepository tenant;
    private final BusinessNumbers numbers;
    private final StationChangeLog history;
    private final StationWriteRepository writes;
    private final ApplyBeaconMapping beacons;
    private final JsonMapper json;

    private record Target(int line, String source, String site, String action, String data) {}

    public void execute(String job) {
        var snapshot = tx.execute(t -> tenant.lockStatus().snapshot());
        if (snapshot != null
                && snapshot.current() != null
                && snapshot.current().status().equals("ENDED")) {
            tx.executeWithoutResult(t -> {
                var now = tenant.lockStatus().snapshot().current();
                if (now == null || !now.status().equals("ENDED")) return;
                repository.blockRows(job);
                repository.blockAttempts(job);
            });
            return;
        }

        for (int i = 0; i < 100; i++) {
            Boolean more = tx.execute(t -> {
                var locked = tenant.lockStatus();
                var actual = locked.snapshot().current();
                if (actual == null || !snapshotCheck.hasReconciledStatus(locked)) return false;
                if (actual != null && actual.status().equals("ENDED")) return false;
                var current = repository.lockAttempt(job);
                if (current.isEmpty()) return false;
                long seq = current.get();
                var rows = repository.lockTargets(
                        job,
                        seq,
                        (r, n) -> new Target(
                                r.getInt(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5)));
                if (rows.isEmpty()) return false;
                var first = rows.getFirst();
                if (!first.data.isEmpty()) station(job, seq, first);
                else {
                    var outcomes = beacons.execute(
                            job,
                            first.site.isEmpty() ? null : first.site,
                            rows.stream()
                                    .map(r -> new ApplyBeaconMapping.Row(
                                            r.source, ApplyBeaconMapping.Action.valueOf(r.action)))
                                    .toList());
                    for (var row : rows) {
                        String result =
                                Objects.requireNonNull(outcomes.get(row.source)).name();
                        if (result.startsWith("STN_")) save(job, seq, row.line, null, null, result);
                        else save(job, seq, row.line, null, result, null);
                    }
                }
                var status = repository.resultStatus(job, seq);
                repository.updateAttempt(status, job, seq);
                return status.equals("RUNNING")
                        || (status.equals("HELD") && repository.isResolved(job, first.line, seq));
            });
            if (!Boolean.TRUE.equals(more)) break;
        }
    }

    private void station(String job, long seq, Target row) {
        var info = ReceiveStationImport.info(json.readTree(row.data));
        try {
            writes.checkArea(info);
        } catch (BusinessException e) {
            if (e.getErrorCode() == StationErrorCode.STN_INVALID_AREA) {
                save(job, seq, row.line, null, null, "STN_AREA_MISMATCH");
                return;
            }
            if (e.getErrorCode() == StationErrorCode.STN_AREA_UNAVAILABLE) {
                save(job, seq, row.line, null, null, "STN_ROW_HELD");
                return;
            }
            throw e;
        }
        if (repository.stationExists(info.stationName(), info.latitude(), info.longitude())) {
            save(job, seq, row.line, null, null, "STN_STATION_DUPLICATE");
            return;
        }
        var station = Station.register(numbers.next(names.tenantId().orElseThrow()), info);
        history.imported(station, job);
        save(job, seq, row.line, station.getStationId(), null, null);
    }

    private void save(
            String job, long seq, int line, @Nullable String id, @Nullable String beacon, @Nullable String reason) {
        String status = reason == null ? "SUCCEEDED" : reason.equals("STN_ROW_HELD") ? "HELD" : "FAILED";
        repository.saveResult(status, id, beacon, reason, job, seq, line);
    }
}
