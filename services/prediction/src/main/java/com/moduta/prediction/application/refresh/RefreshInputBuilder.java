package com.moduta.prediction.application.refresh;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.domain.copy.TargetStation;
import com.moduta.prediction.domain.ops.OpsCenter;
import com.moduta.prediction.domain.ops.ReceivedOps;
import com.moduta.prediction.domain.refresh.CenterInput;
import com.moduta.prediction.domain.refresh.PredictionStateRepository;
import com.moduta.prediction.domain.refresh.RefreshInput;
import com.moduta.prediction.domain.refresh.RefreshOmissionRepository;
import com.moduta.prediction.domain.refresh.RefreshTiming;
import com.moduta.prediction.domain.refresh.RequestType;
import com.moduta.prediction.domain.refresh.StationInput;
import com.moduta.prediction.domain.relocation.CurrentPlan;
import com.moduta.prediction.domain.relocation.RelocationPlanRepository;
import com.moduta.prediction.domain.stock.StationStockRepository;
import com.moduta.prediction.domain.usage.UsageCounts;
import com.moduta.prediction.domain.usage.UsageEventRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 세 요청이 함께 쓰는 갱신 입력을 만든다(F-PRD-05 3단계). */
@Component
@RequiredArgsConstructor
class RefreshInputBuilder {

    /** 이용 건수를 세는 구간(분). AI팀과 정한 배열의 순서다 */
    private static final List<Integer> USAGE_MINUTES = List.of(10, 30, 60);

    private static final List<Integer> NO_USAGE = List.of(0, 0, 0);

    private final RefreshTiming timing;
    private final StationStockRepository stocks;
    private final UsageEventRepository usages;
    private final RelocationPlanRepository plans;
    private final RefreshOmissionRepository omissions;
    private final PredictionStateRepository state;
    private final DatabaseTime databaseTime;

    /**
     * 지금까지 받은 기록으로 만든다.
     *
     * @param targets 예측 대상 대여소. 담당 센터를 모르는 것은 뺀다
     * @param isUsageLagged 이용 이벤트가 밀려 건수를 셀 수 없는지
     */
    RefreshInput build(OffsetDateTime baseAt, List<TargetStation> targets, ReceivedOps ops, boolean isUsageLagged) {
        List<StationInput> stations = stations(baseAt, targets, isUsageLagged);
        Map<String, Set<String>> stationIdsByCenter = stations.stream()
                .collect(Collectors.groupingBy(
                        StationInput::centerId,
                        TreeMap::new,
                        Collectors.mapping(StationInput::stationId, Collectors.toSet())));
        Map<String, CurrentPlan> currentPlans = plans.findCurrent(baseAt);
        RequestType requestType = requestType(baseAt, stations, stationIdsByCenter.keySet(), currentPlans);

        List<CenterInput> centers = new ArrayList<>();
        stationIdsByCenter.forEach((centerId, stationIds) -> centers.add(new CenterInput(
                centerId,
                requestedOnly(ops.centers().get(centerId), stationIds),
                requestType == RequestType.FULL_PLAN ? null : requestedOnly(currentPlans.get(centerId), stationIds))));
        return new RefreshInput(
                baseAt,
                timing.snapshotAt(baseAt),
                databaseTime.now().atOffset(ZoneOffset.UTC),
                ops.receivedAt(),
                stations,
                centers,
                requestType,
                isUsageLagged);
    }

    private List<StationInput> stations(OffsetDateTime baseAt, List<TargetStation> targets, boolean isUsageLagged) {
        OffsetDateTime snapshotAt = timing.snapshotAt(baseAt);
        OffsetDateTime collectStartedAt = state.findCollectStartedAt();
        Map<String, Integer> stockCounts = stocks.findCountsBefore(snapshotAt);
        Map<String, UsageCounts> usageCounts = usages.countRecent(snapshotAt);
        List<Boolean> countable = USAGE_MINUTES.stream()
                .map(minutes ->
                        !isUsageLagged && !snapshotAt.minusMinutes(minutes).isBefore(collectStartedAt))
                .toList();

        List<StationInput> stations = new ArrayList<>();
        for (TargetStation target : targets) {
            String centerId = target.centerId();
            if (centerId == null) {
                continue;
            }
            UsageCounts usage = usageCounts.get(target.stationId());
            stations.add(new StationInput(
                    target.stationId(),
                    centerId,
                    target.rackCount(),
                    stockCounts.get(target.stationId()),
                    countableOnly(usage == null ? NO_USAGE : usage.rents(), countable),
                    countableOnly(usage == null ? NO_USAGE : usage.returns(), countable)));
        }
        return stations;
    }

    /** 기록을 모으기 전의 구간은 0이 아니라 비운다(D-PRD-20). */
    private static List<@Nullable Integer> countableOnly(List<Integer> counts, List<Boolean> countable) {
        List<@Nullable Integer> values = new ArrayList<>();
        for (int i = 0; i < counts.size(); i++) {
            values.add(countable.get(i) ? counts.get(i) : null);
        }
        return values;
    }

    /** 전체 계획을 요청할지 정한다(D-PRD-34). 센터 하나 때문이어도 지자체 전체를 전체 계획으로 요청한다. */
    private RequestType requestType(
            OffsetDateTime baseAt,
            List<StationInput> stations,
            Set<String> centerIds,
            Map<String, CurrentPlan> currentPlans) {
        if (timing.isPlanBoundary(baseAt) || state.isFullPlanNeeded() || plans.hasOutdatedStation(baseAt)) {
            return RequestType.FULL_PLAN;
        }
        List<String> unplanned =
                centerIds.stream().filter(id -> !currentPlans.containsKey(id)).toList();
        if (unplanned.size() == centerIds.size()
                || !(unplanned.isEmpty() || omissions.findCentersWithoutPlan().containsAll(unplanned))
                || hasNewStation(stations, currentPlans)) {
            return RequestType.FULL_PLAN;
        }
        return RequestType.TRUCK_TARGETS;
    }

    /**
     * 지금 계획을 받은 뒤에 들어와 재고 기준이 없는 대여소가 있는지. 재고를 모르면 AI가 기준을 계산할 수 없어 세지 않는다. 요청했는데 받지 못한 대여소를 세면 전체 계획을
     * 되풀이하게 된다.
     */
    private boolean hasNewStation(List<StationInput> stations, Map<String, CurrentPlan> currentPlans) {
        Set<String> plannedIds = currentPlans.values().stream()
                .flatMap(plan -> plan.stationIds().stream())
                .collect(Collectors.toSet());
        List<String> unplanned = stations.stream()
                .filter(station -> station.stockCount() != null)
                .filter(station -> currentPlans.containsKey(station.centerId()))
                .map(StationInput::stationId)
                .filter(id -> !plannedIds.contains(id))
                .toList();
        return !unplanned.isEmpty() && !omissions.findStationsWithoutStandard().containsAll(unplanned);
    }

    /** 요청에 없는 대여소가 센터의 작업에 있으면 AI 서버가 요청 전체를 거절한다. */
    private static @Nullable OpsCenter requestedOnly(@Nullable OpsCenter center, Set<String> stationIds) {
        return center == null ? null : center.withStations(stationIds);
    }

    /** 대여소 목록이 빈 계획을 담아도 요청 전체를 거절하므로, 요청에 든 대여소가 없는 계획은 뺀다. */
    private static @Nullable CurrentPlan requestedOnly(@Nullable CurrentPlan plan, Set<String> stationIds) {
        if (plan == null) {
            return null;
        }
        CurrentPlan requested = plan.withStations(stationIds);
        return requested.standards().isEmpty() ? null : requested;
    }
}
