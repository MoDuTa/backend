package com.moduta.settlement.domain.monthly;

import org.jspecify.annotations.Nullable;

/**
 * 중앙이 월 정산을 고르는 조건(F-SET-02)
 *
 * @param tenantId 없으면 모든 지자체
 * @param status 없으면 모든 상태
 */
public record MonthlySettlementFilter(
        MonthRange range,
        @Nullable String tenantId,
        @Nullable SettlementStatus status) {}
