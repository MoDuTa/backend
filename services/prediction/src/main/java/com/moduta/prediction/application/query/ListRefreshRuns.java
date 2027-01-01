package com.moduta.prediction.application.query;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.prediction.application.query.dto.ListRefreshRunsResult;
import com.moduta.prediction.application.query.dto.RefreshRunResult;
import com.moduta.prediction.domain.PredictionErrorCode;
import com.moduta.prediction.domain.QueryPeriod;
import com.moduta.prediction.domain.refresh.RefreshCall;
import com.moduta.prediction.domain.refresh.RefreshCallRepository;
import com.moduta.prediction.domain.refresh.RefreshRun;
import com.moduta.prediction.domain.refresh.RefreshRunRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-PRD-02 갱신 기록·예측 오차 조회: 갱신 기록 */
@Service
@RequiredArgsConstructor
public class ListRefreshRuns {

    private final SnapshotReader snapshot;
    private final RefreshRunRepository runs;
    private final RefreshCallRepository calls;
    private final CursorCodec cursors;
    private final DeploymentNames names;

    /** 진행 중인 회차가 끝나는 사이에 읽어도 회차와 호출이 어긋나지 않게 같은 시점으로 읽는다. */
    public ListRefreshRunsResult execute(
            QueryPeriod period, @Nullable String bundleVersion, @Nullable String cursor, int size) {
        @Nullable
        Object[] conditions = {
            "API-PRD-05",
            names.tenantId().orElseThrow().value(),
            period.from().toInstant(),
            period.to().toInstant(),
            bundleVersion,
            size
        };
        OffsetDateTime before = cursors.decode(cursor, OffsetDateTime.class, conditions);
        if (before != null && !period.contains(before)) {
            throw new BusinessException(PredictionErrorCode.PRD_INVALID_INPUT);
        }
        PageSlice<RefreshRunResult, OffsetDateTime> page = snapshot.read(now -> {
            List<RefreshRun> rows = period.retainedAt(now)
                    .map(retained -> runs.findPage(retained, bundleVersion, before, size + 1))
                    .orElseGet(List::of);
            PageSlice<RefreshRun, OffsetDateTime> slice = PageSlice.of(rows, size, RefreshRun::baseAt);
            Map<OffsetDateTime, List<RefreshCall>> callsByRun = findCalls(slice.items());
            return slice.map(run -> new RefreshRunResult(run, callsByRun.getOrDefault(run.baseAt(), List.of())));
        });
        return new ListRefreshRunsResult(page.items(), cursors.encode(page.nextKey(), conditions), size);
    }

    private Map<OffsetDateTime, List<RefreshCall>> findCalls(List<RefreshRun> page) {
        return page.isEmpty()
                ? Map.of()
                : calls.findBetween(page.getLast().baseAt(), page.getFirst().baseAt());
    }
}
