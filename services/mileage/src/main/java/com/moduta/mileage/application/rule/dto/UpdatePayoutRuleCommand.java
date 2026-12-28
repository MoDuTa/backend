package com.moduta.mileage.application.rule.dto;

import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-MIL-01 지급 기준 설정 요청 명령. */
@Getter
@Builder
public class UpdatePayoutRuleCommand {
    private final @Nullable Integer minPayout;
    private final @Nullable Integer maxPayout;
    private final @Nullable Integer rideLimit;
    private final @Nullable Integer dailyLimit;
    private final @Nullable Integer monthlyLimit;
    private final @Nullable String changeReason;
    private final @Nullable String expectedRuleId;
}
