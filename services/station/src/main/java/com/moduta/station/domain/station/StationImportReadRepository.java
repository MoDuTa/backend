package com.moduta.station.domain.station;

import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-05·10 일괄 등록 시도와 최신 행별 결과 조회. */
@Repository
@RequiredArgsConstructor
public class StationImportReadRepository {
    private final JdbcClient jdbc;

    public record Job(String stage, int total, long seq, String status) {}

    private static final String LATEST = """
 from import_row r join lateral (select * from import_result where job_id=r.job_id and row_no=r.row_no order by resume_seq desc limit 1) t on true where r.job_id=?
 """;

    public Optional<Job> latestJob(String job) {
        return jdbc.sql(
                        "select stage,batch_count,resume_seq,status from import_job join import_attempt using(job_id) where job_id=? order by resume_seq desc limit 1")
                .param(job)
                .query((r, i) -> new Job(r.getString(1), r.getInt(2), r.getLong(3), r.getString(4)))
                .optional();
    }

    public List<Integer> missingBatches(int total, String job) {
        return jdbc.sql(
                        "select n from generate_series(1,?) n where not exists(select from import_batch where job_id=? and batch_no=n) order by n")
                .params(total, job)
                .query(Integer.class)
                .list();
    }

    public long finishedCount(String job) {
        return jdbc.sql("select count(*) " + LATEST + " and t.finished_at is not null")
                .param(job)
                .query(Long.class)
                .single();
    }

    public record ResultRow(
            int rowNo,
            String sourceKey,
            long resumeSeq,
            String status,
            @Nullable String stationId,
            @Nullable String beaconStatus,
            @Nullable String failureReason) {}

    public List<ResultRow> latestRows(String job, int after) {
        return jdbc.sql(
                        "select r.row_no,r.source_key,t.resume_seq,t.status,t.issued_station_id,t.beacon_status,t.failure_reason "
                                + LATEST + " and r.row_no>? order by r.row_no limit 5001")
                .params(job, after)
                .query((r, i) -> new ResultRow(
                        r.getInt(1),
                        r.getString(2),
                        r.getLong(3),
                        r.getString(4),
                        r.getString(5),
                        r.getString(6),
                        r.getString(7)))
                .list();
    }

    public boolean noSuccess(String job) {
        return jdbc.sql("select not exists(select from import_result where job_id=? and status='SUCCEEDED')")
                .param(job)
                .query(Boolean.class)
                .single();
    }
}
