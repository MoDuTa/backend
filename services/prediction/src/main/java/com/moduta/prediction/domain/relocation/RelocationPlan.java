package com.moduta.prediction.domain.relocation;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 센터 하나의 재배치 계획.
 *
 * @param goals 초기 트럭 목표. 재고 기준은 있고 목표만 보류됐거나 어긋난 대여소는 들어 있지 않다
 */
public record RelocationPlan(
        String centerId,
        String planId,
        OffsetDateTime validFrom,
        OffsetDateTime validUntil,
        List<StockStandard> standards,
        List<TruckGoal> goals) {

    public Map<String, TruckGoal> goalsByStation() {
        return goals.stream().collect(Collectors.toMap(TruckGoal::stationId, Function.identity()));
    }
}
