package com.moduta.station.application.station;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import com.moduta.station.domain.station.StationImportReadRepository;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** F-STN-05·10 대여소와 비콘 일괄 등록. */
@Service
@RequiredArgsConstructor
public class ReadStationImport {
    private final StationImportReadRepository repository;
    private final TenantSnapshotRepository tenant;
    private final CursorCodec cursors;
    private final DeploymentNames deployment;

    public record Position(long seq, int row) {}

    public record Row(
            int rowNo,
            String sourceKey,
            long resumeSeq,
            String status,
            @Nullable String stationId,
            @Nullable String beaconStatus,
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

    private record Job(String stage, int total, long seq, String status) {}

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Response execute(String job, String stage, @Nullable String cursor) {
        ReceiveStationImport.validate(job, stage);
        var state = tenant.lockStatus().snapshot().current();
        boolean blocked = state != null && state.status().equals("ENDED");
        var jobInfo =
                repository.latestJob(job, (r, i) -> new Job(r.getString(1), r.getInt(2), r.getLong(3), r.getString(4)));
        if (jobInfo.isEmpty()) {
            ReceiveStationImport.check(cursor == null);
            return new Response(
                    new Result(
                            job,
                            stage,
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
        var info = jobInfo.get();
        if (!stage.equals(info.stage)) throw new BusinessException(STN_IMPORT_CONFLICT);
        Object[] filter = {"API-STN-13", deployment.tenantId().orElseThrow().value(), job, stage};
        var after = cursors.decode(cursor, Position.class, filter);
        if (after != null && after.seq != info.seq) throw new BusinessException(STN_RESULT_CURSOR_CHANGED);
        if (info.total < 1 || info.total > ReceiveStationImport.MAX_BATCHES)
            throw new BusinessException(STN_IMPORT_CONFLICT);
        var missing = repository.missingBatches(info.total, job);
        String status = switch (info.status) {
            case "FINISHED" -> "COMPLETED";
            case "RECEIVING" -> blocked ? "BLOCKED" : info.status;
            case "BLOCKED" -> info.status;
            default -> "PROCESSING";
        };
        long count = repository.finishedCount(job);
        List<Row> rows = List.of();
        if (Set.of("FINISHED", "HELD", "BLOCKED").contains(info.status)) {
            rows = repository.latestRows(
                    job,
                    after == null ? 1 : after.row,
                    (r, i) -> new Row(
                            r.getInt(1),
                            r.getString(2),
                            r.getLong(3),
                            r.getString(4),
                            r.getString(5),
                            r.getString(6),
                            r.getString(7),
                            blocked && Set.of("FAILED", "NOT_REGISTERED").contains(r.getString(4))));
        }
        String next = rows.size() > 5000 ? cursors.encode(new Position(info.seq, rows.get(4999).rowNo), filter) : null;
        boolean none = blocked && repository.noSuccess(job);
        return new Response(
                new Result(
                        job,
                        stage,
                        status,
                        info.seq,
                        missing,
                        count,
                        blocked,
                        blocked ? 0 : null,
                        none,
                        rows.stream().limit(5000).toList()),
                new Page(next, 5000));
    }
}
