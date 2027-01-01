package com.moduta.prediction.application.query;

import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.RefreshCallRepository;
import com.moduta.prediction.domain.refresh.RefreshTiming;
import com.moduta.prediction.domain.relocation.CenterPlan;
import com.moduta.prediction.domain.relocation.CenterPlanStateRepository;
import com.moduta.prediction.domain.relocation.PlannedStation;
import com.moduta.prediction.domain.relocation.RelocationPlanRepository;
import com.moduta.prediction.domain.stock.StationStockRepository;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 포화도 단계에 쓸 재고 기준과 재고를 읽는다. 시민 지도와 관리자 화면이 같은 단계를 보여 주게 함께 쓴다. */
@Component
@RequiredArgsConstructor
class SaturationReader {

    private final CenterPlanStateRepository planStates;
    private final RelocationPlanRepository relocationPlans;
    private final StationStockRepository stocks;
    private final RefreshCallRepository calls;
    private final RefreshTiming timing;

    SaturationView read(Collection<String> stationIds, OffsetDateTime now) {
        List<CenterPlan> plans = planStates.findPlans();
        return new SaturationView(
                plans.stream().collect(Collectors.toMap(CenterPlan::centerId, Function.identity())),
                usableCenterIds(plans, now),
                relocationPlans.findStations(plans, stationIds).stream()
                        .collect(Collectors.toMap(PlannedStation::stationId, Function.identity())),
                stocks.findLatest(stationIds));
    }

    /** 2시간 경계에 끝난 직전 계획은 그 경계 회차의 트럭 호출이 끝나거나 다음 10분 경계가 될 때까지 더 쓴다(R-PRD-03, D-PRD-26). */
    private Set<String> usableCenterIds(List<CenterPlan> plans, OffsetDateTime now) {
        Map<OffsetDateTime, Boolean> isTruckFinished = new HashMap<>();
        Set<String> centerIds = new HashSet<>();
        for (CenterPlan plan : plans) {
            OffsetDateTime boundary = plan.validUntil();
            boolean isJustEnded = !now.isBefore(boundary) && now.isBefore(timing.validUntil(boundary));
            if (plan.isValidAt(now)
                    || (isJustEnded
                            && !isTruckFinished.computeIfAbsent(
                                    boundary, base -> calls.isFinished(base, ApiType.TRUCK)))) {
                centerIds.add(plan.centerId());
            }
        }
        return centerIds;
    }
}
