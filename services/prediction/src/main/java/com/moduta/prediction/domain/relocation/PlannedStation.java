package com.moduta.prediction.domain.relocation;

import org.jspecify.annotations.Nullable;

/**
 * 계획에 든 대여소 하나의 재고 기준과 가장 최근 방향·목표.
 *
 * @param direction 목표가 보류되거나 빠졌으면 null. '없음'(NONE)과 다르다
 * @param truckTargetStock 방향이 없거나 NONE이면 null
 * @param policyReason 목표를 규칙으로 대신 정했거나 근무 외일 때의 사유
 */
public record PlannedStation(
        String centerId,
        StockStandard standard,
        @Nullable Direction direction,
        @Nullable Integer truckTargetStock,
        @Nullable String policyReason) {

    public String stationId() {
        return standard.stationId();
    }
}
