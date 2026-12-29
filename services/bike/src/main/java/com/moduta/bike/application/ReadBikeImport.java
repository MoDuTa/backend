package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIK-07 재개 순번에 맞춰 등록 결과를 페이지 단위로 조회한다. */
@Service
@RequiredArgsConstructor
public class ReadBikeImport {
    private final JdbcClient db;
    private final TenantBikeRepository tenant;
    private final DeploymentNames deployment;

    public record Row(
            int rowNo,
            String sourceKey,
            long resumeSeq,
            String status,
            @Nullable String bikeNo,
            @Nullable String failureReason,
            boolean notRegistered) {}

    public record Page(@Nullable String nextCursor, int size) {}

    public record Response(Result data, Page page) {}

    public record Result(
            String jobId,
            String stage,
            String status,
            @Nullable Long lastResumeSeq,
            List<Integer> missingBatchNos,
            long completedCount,
            boolean writesBlocked,
            @Nullable Integer inFlightWrites,
            boolean stageNotRegistered,
            List<Row> rows) {}

    private record Job(int total, long seq) {}

    private static final String LATEST = """
 from bike_import_row r join lateral (
 select resume_seq,attempt_status,failure_reason from bike_import_attempt a
 where a.job_id=r.job_id and a.row_no=r.row_no order by resume_seq desc limit 1
 ) t on true left join bike b on b.bike_id=r.bike_id where r.job_id=?
 """;

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Response execute(String job, @Nullable String cursor) {
        tenant.lockForRegistration();
        boolean blocked = tenant.blocked();
        var state = db.sql("select batch_count,last_resume_seq from bike_import_job where job_id=?")
                .param(job)
                .query((r, i) -> new Job(r.getInt(1), r.getLong(2)))
                .optional();
        if (state.isEmpty()) {
            if (cursor != null) throw new BusinessException(BIK_INVALID_CURSOR);
            return new Response(
                    new Result(
                            job,
                            "BIKE",
                            "NOT_RECEIVED",
                            null,
                            List.of(),
                            0,
                            blocked,
                            blocked ? 0 : null,
                            blocked,
                            List.of()),
                    new Page(null, 5000));
        }
        var current = state.get();
        var missing =
                db.sql("""
 select n from generate_series(1,?) n where not exists
 (select from bike_import_batch where job_id=? and batch_no=n) order by n
 """).params(current.total, job).query(Integer.class).list();
        String prefix = deployment.tenantId().orElseThrow().value() + ":" + job + ":";
        int after = 0;
        if (cursor != null) {
            if (!cursor.startsWith(prefix)) throw new BusinessException(BIK_INVALID_CURSOR);
            var parts = cursor.substring(prefix.length()).split(":", -1);
            try {
                if (parts.length != 2) throw new NumberFormatException();
                long seq = Long.parseLong(parts[0]);
                after = Integer.parseInt(parts[1]);
                if (seq < 0 || seq > current.seq || after < 2) throw new NumberFormatException();
                if (seq != current.seq) throw new BusinessException(BIK_RESULT_CHANGED);
                if (!db.sql(
                                "select count(*) filter(where row_no=?)=1 and count(*) filter(where row_no<=?)%5000=0 and max(row_no)>? from bike_import_row where job_id=?")
                        .params(after, after, after, job)
                        .query(Boolean.class)
                        .single()) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                throw new BusinessException(BIK_INVALID_CURSOR);
            }
        }
        if (!missing.isEmpty())
            return new Response(
                    new Result(
                            job,
                            "BIKE",
                            blocked ? "BLOCKED" : "RECEIVING",
                            current.seq,
                            missing,
                            0,
                            blocked,
                            blocked ? 0 : null,
                            blocked,
                            List.of()),
                    new Page(null, 5000));
        long[] stats = db.sql(
                        "select count(*),count(*) filter(where attempt_status in ('SUCCEEDED','FAILED','REJECTED','BLOCKED')),count(r.bike_id),count(*) filter(where attempt_status='HELD') "
                                + LATEST)
                .param(job)
                .query((r, i) -> new long[] {r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4)})
                .single();
        boolean done = stats[0] == stats[1];
        List<Row> rows = List.of();
        String next = null;
        if (blocked || done || stats[3] > 0) {
            rows = db.sql("select r.row_no,r.source_bike_ref,resume_seq,attempt_status,b.bike_no,failure_reason "
                            + LATEST + " and r.row_no>? order by r.row_no limit 5001")
                    .params(job, after)
                    .query((r, i) -> {
                        String status = switch (r.getString(4)) {
                            case "QUEUED" -> "PENDING";
                            case "WRITING" -> "RUNNING";
                            default -> r.getString(4);
                        };
                        boolean absent = blocked && r.getString(5) == null;
                        return new Row(
                                r.getInt(1),
                                r.getString(2),
                                r.getLong(3),
                                absent ? "NOT_REGISTERED" : status,
                                r.getString(5),
                                absent ? "BIK_WRITE_BLOCKED" : r.getString(6),
                                absent);
                    })
                    .list();
            if (rows.size() > 5000) {
                rows = rows.subList(0, 5000);
                next = prefix + current.seq + ":" + rows.getLast().rowNo;
            }
        }
        return new Response(
                new Result(
                        job,
                        "BIKE",
                        blocked ? "BLOCKED" : done ? "COMPLETED" : "PROCESSING",
                        current.seq,
                        missing,
                        blocked ? stats[0] : stats[1],
                        blocked,
                        blocked ? 0 : null,
                        blocked && stats[2] == 0,
                        rows),
                new Page(next, 5000));
    }
}
