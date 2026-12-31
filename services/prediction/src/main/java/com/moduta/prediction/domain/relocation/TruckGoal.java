package com.moduta.prediction.domain.relocation;

import org.jspecify.annotations.Nullable;

/**
 * 대여소 하나의 트럭 목표.
 *
 * @param truckTargetStock 작업 뒤의 목표 재고. 방향이 '없음'일 때만 null
 * @param policyReason 규칙으로 대신 정한 사유. 없으면 null
 * @param interventionPercent AI가 고른 개입률. 규칙으로 정했으면 null
 */
public record TruckGoal(
        String stationId,
        Direction direction,
        @Nullable Integer truckTargetStock,
        String policy,
        String policyVersion,
        @Nullable String policyReason,
        @Nullable Integer interventionPercent) {}
