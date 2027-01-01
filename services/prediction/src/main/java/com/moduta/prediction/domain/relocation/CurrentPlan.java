package com.moduta.prediction.domain.relocation;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 지금 유효한 센터의 계획과 재고 기준(D-PRD-34) */
public record CurrentPlan(
        String centerId,
        String planId,
        OffsetDateTime validFrom,
        OffsetDateTime validUntil,
        List<StockStandard> standards) {

    /** 고른 대여소의 재고 기준만 남긴 계획 */
    public CurrentPlan withStations(Set<String> stationIds) {
        return new CurrentPlan(
                centerId,
                planId,
                validFrom,
                validUntil,
                standards.stream()
                        .filter(standard -> stationIds.contains(standard.stationId()))
                        .toList());
    }

    public Set<String> stationIds() {
        return standards.stream().map(StockStandard::stationId).collect(Collectors.toUnmodifiableSet());
    }
}
