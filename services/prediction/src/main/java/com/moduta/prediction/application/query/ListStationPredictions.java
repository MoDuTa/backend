package com.moduta.prediction.application.query;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.prediction.application.query.dto.ListStationPredictionsResult;
import com.moduta.prediction.application.query.dto.StationPredictionResult;
import com.moduta.prediction.domain.copy.StationCopyRepository;
import com.moduta.prediction.domain.copy.TargetStation;
import com.moduta.prediction.domain.copy.TenantSnapshotRepository;
import com.moduta.prediction.domain.refresh.PredictionApiStateRepository;
import com.moduta.prediction.domain.refresh.PredictionStateRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-PRD-01 예측 현황 조회(관리자). 지자체 관리자, 중앙 관리자, ROOT가 같은 값을 본다. */
@Service
@RequiredArgsConstructor
public class ListStationPredictions {

    private final SnapshotReader snapshot;
    private final StationPredictionReader predictions;
    private final TenantSnapshotRepository tenants;
    private final StationCopyRepository stations;
    private final PredictionStateRepository state;
    private final PredictionApiStateRepository apiStates;
    private final CursorCodec cursors;
    private final DeploymentNames names;

    /**
     * 한 쪽을 읽는다.
     *
     * @param stationIds 비어 있으면 예측 대상 대여소 전부를 나눠 준다. 있으면 그 대여소만 한 번에 주고 커서와 크기를 쓰지 않는다
     */
    public ListStationPredictionsResult execute(List<String> stationIds, @Nullable String cursor, int size) {
        if (!stationIds.isEmpty()) {
            return snapshot.read(now -> result(readChosen(stationIds, now), null, size));
        }
        Object[] conditions = {"API-PRD-02", names.tenantId().orElseThrow().value(), size};
        String after = cursors.decode(cursor, String.class, conditions);
        return snapshot.read(now -> {
            PageSlice<TargetStation, String> page = PageSlice.of(
                    tenants.isRefreshTarget() ? stations.findTargetsAfter(after, size + 1) : List.of(),
                    size,
                    TargetStation::stationId);
            return result(predictions.read(page.items(), now), cursors.encode(page.nextKey(), conditions), size);
        });
    }

    private List<StationPredictionResult> readChosen(List<String> stationIds, OffsetDateTime now) {
        List<TargetStation> targets = tenants.isRefreshTarget() ? stations.findTargets(stationIds) : List.of();
        Map<String, StationPredictionResult> rows = predictions.read(targets, now).stream()
                .collect(Collectors.toMap(StationPredictionResult::getStationId, Function.identity()));
        return stationIds.stream()
                .distinct()
                .sorted()
                .map(id -> rows.getOrDefault(id, StationPredictionResult.notTarget(id)))
                .toList();
    }

    private ListStationPredictionsResult result(
            List<StationPredictionResult> rows, @Nullable String nextCursor, int size) {
        return new ListStationPredictionsResult(
                state.findLastTruckSavedBaseAt().orElse(null), apiStates.findAll(), rows, nextCursor, size);
    }
}
