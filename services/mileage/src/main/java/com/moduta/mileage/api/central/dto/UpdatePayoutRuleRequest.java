package com.moduta.mileage.api.central.dto;

import org.jspecify.annotations.Nullable;

/** API-MIL-02 지급 기준 설정 요청 본문. */
public record UpdatePayoutRuleRequest(
        @Nullable Integer minPayout,
        @Nullable Integer maxPayout,
        @Nullable Integer rideLimit,
        @Nullable Integer dailyLimit,
        @Nullable Integer monthlyLimit,
        @Nullable String changeReason,
        @Nullable String expectedRuleId) {}
