package com.moduta.station.domain.station;

import java.math.BigDecimal;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-05·10 일괄 등록 작업 선점과 행별 처리 결과 저장. */
@Repository
@RequiredArgsConstructor
public class StationImportProcessingRepository {
    private final JdbcClient jdbc;

    public record Target(int line, String source, String site, String action, String data) {}

    public List<String> pendingJobs() {
        return jdbc.sql(
                        "select job_id from import_attempt where status in ('READY','RUNNING','HELD') order by updated_at limit 20")
                .query(String.class)
                .list();
    }

    public void blockRows(String job) {
        jdbc.sql(
                        "update import_result set status='NOT_REGISTERED',failure_reason='STN_WRITE_BLOCKED',finished_at=clock_timestamp() where job_id=? and status in ('PENDING','HELD')")
                .param(job)
                .update();
    }

    public void blockAttempts(String job) {
        jdbc.sql(
                        "update import_attempt set status='BLOCKED',ended_at=clock_timestamp() where job_id=? and ended_at is null")
                .param(job)
                .update();
    }

    public Optional<Long> lockAttempt(String job) {
        return jdbc.sql(
                        "select resume_seq from import_attempt where job_id=? and status in ('READY','RUNNING','HELD') for update skip locked")
                .param(job)
                .query(Long.class)
                .optional();
    }

    public List<Target> lockTargets(String job, long seq) {
        return jdbc.sql("""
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
    }

    public String resultStatus(String job, long seq) {
        return jdbc.sql("""
 select case when bool_or(status='PENDING') then 'RUNNING' when bool_or(status='HELD') then 'HELD' else 'FINISHED' end from import_result where job_id=? and resume_seq=?
 """).params(job, seq).query(String.class).single();
    }

    public void updateAttempt(String status, String job, long seq) {
        jdbc.sql(
                        "update import_attempt set status=?,ended_at=case when ?='FINISHED' then clock_timestamp() end where job_id=? and resume_seq=?")
                .params(status, status, job, seq)
                .update();
    }

    public boolean isResolved(String job, int line, long seq) {
        return jdbc.sql("select status<>'HELD' from import_result where job_id=? and row_no=? and resume_seq=?")
                .params(job, line, seq)
                .query(Boolean.class)
                .single();
    }

    public boolean stationExists(String name, BigDecimal latitude, BigDecimal longitude) {
        return jdbc.sql(
                        "select exists(select from station where status<>'CLOSED' and station_name=? and latitude=? and longitude=?)")
                .params(name, latitude, longitude)
                .query(Boolean.class)
                .single();
    }

    public void saveResult(
            String status,
            @Nullable String id,
            @Nullable String beacon,
            @Nullable String reason,
            String job,
            long seq,
            int line) {
        jdbc.sql("""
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
