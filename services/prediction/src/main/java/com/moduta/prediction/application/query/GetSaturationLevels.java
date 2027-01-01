package com.moduta.prediction.application.query;

import com.moduta.prediction.application.query.dto.GetSaturationLevelsResult;
import com.moduta.prediction.application.query.dto.GetSaturationLevelsResult.Station;
import com.moduta.prediction.domain.copy.StationCopyRepository;
import com.moduta.prediction.domain.copy.TargetStation;
import com.moduta.prediction.domain.copy.TenantSnapshotRepository;
import com.moduta.prediction.domain.refresh.PredictionStateRepository;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-PRD-01 예측 현황 조회(시민 지도). 포화도 단계와 마지막 갱신 시각만 준다(D-PRD-08). */
@Service
@RequiredArgsConstructor
public class GetSaturationLevels {

    private final SnapshotReader snapshot;
    private final SaturationReader saturations;
    private final TenantSnapshotRepository tenants;
    private final StationCopyRepository stations;
    private final PredictionStateRepository state;

    /** 요청한 순서로 답한다. 같은 번호가 여러 번이면 처음 나온 자리에 한 번만 답한다. */
    public GetSaturationLevelsResult execute(List<String> stationIds) {
        return snapshot.read(now -> read(new LinkedHashSet<>(stationIds), now));
    }

    private GetSaturationLevelsResult read(Collection<String> stationIds, OffsetDateTime now) {
        Set<String> targetIds = tenants.isRefreshTarget()
                ? stations.findTargets(stationIds).stream()
                        .map(TargetStation::stationId)
                        .collect(Collectors.toSet())
                : Set.of();
        SaturationView view = saturations.read(targetIds, now);
        return new GetSaturationLevelsResult(
                state.findLastTruckSavedBaseAt().orElse(null),
                stationIds.stream()
                        .map(id -> new Station(
                                id, targetIds.contains(id) ? view.of(id).level() : null))
                        .toList());
    }
}
