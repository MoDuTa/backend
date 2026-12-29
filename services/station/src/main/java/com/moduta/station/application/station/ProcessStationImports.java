package com.moduta.station.application.station;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.station.domain.StationErrorCode;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import com.moduta.station.domain.station.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-05·10 대여소와 비콘 일괄 등록. */
@Service
@RequiredArgsConstructor
public class ProcessStationImports {
    private final JdbcClient db;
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
                db.sql(
                                "update import_result set status='NOT_REGISTERED',failure_reason='STN_WRITE_BLOCKED',finished_at=clock_timestamp() where job_id=? and status in ('PENDING','HELD')")
                        .param(job)
                        .update();
                db.sql(
                                "update import_attempt set status='BLOCKED',ended_at=clock_timestamp() where job_id=? and ended_at is null")
                        .param(job)
                        .update();
            });
            return;
        }

        for (int i = 0; i < 100; i++) {
            Boolean more = tx.execute(t -> {
                var locked = tenant.lockStatus();
                var actual = locked.snapshot().current();
                if (actual == null || !snapshotCheck.hasReconciledStatus(locked)) return false;
                if (actual != null && actual.status().equals("ENDED")) return false;
                var current = db.sql(
                                "select resume_seq from import_attempt where job_id=? and status in ('READY','RUNNING','HELD') for update skip locked")
                        .param(job)
                        .query(Long.class)
                        .optional();
                if (current.isEmpty()) return false;
                long seq = current.get();
                var rows = db.sql("""
 with candidates as (select r.*,a.status from import_row r join import_result a using(job_id,row_no)
 where r.job_id=? and a.resume_seq=? and a.status in ('PENDING','HELD')),
 first_row as (select * from candidates order by (status='HELD'),row_no limit 1)
 select c.row_no,c.source_key,coalesce(c.target_station_id,''),coalesce(c.action,'REGISTER'),coalesce(c.source_fields::text,'')
 from candidates c join first_row f on c.row_no=f.row_no or c.target_station_id=f.target_station_id order by c.row_no
 """)
                        .params(job, seq)
                        .query((r, n) ->
                                new Target(r.getInt(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5)))
                        .list();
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
                var status = db.sql("""
 select case when bool_or(status='PENDING') then 'RUNNING' when bool_or(status='HELD') then 'HELD' else 'FINISHED' end from import_result where job_id=? and resume_seq=?
 """).params(job, seq).query(String.class).single();
                db.sql(
                                "update import_attempt set status=?,ended_at=case when ?='FINISHED' then clock_timestamp() end where job_id=? and resume_seq=?")
                        .params(status, status, job, seq)
                        .update();
                return status.equals("RUNNING")
                        || (status.equals("HELD")
                                && db.sql(
                                                "select status<>'HELD' from import_result where job_id=? and row_no=? and resume_seq=?")
                                        .params(job, first.line, seq)
                                        .query(Boolean.class)
                                        .single());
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
        if (db.sql(
                        "select exists(select from station where status<>'CLOSED' and station_name=? and latitude=? and longitude=?)")
                .params(info.stationName(), info.latitude(), info.longitude())
                .query(Boolean.class)
                .single()) {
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
        db.sql("""
 update import_result set status=?,issued_station_id=?,beacon_status=?,failure_reason=?,finished_at=case when ?<>'HELD' then clock_timestamp() end where job_id=? and resume_seq=? and row_no=?
 """)
                .param(status)
                .param(id)
                .param(beacon)
                .param(reason)
                .param(status)
                .param(job)
                .param(seq)
                .param(line)
                .update();
    }
}
