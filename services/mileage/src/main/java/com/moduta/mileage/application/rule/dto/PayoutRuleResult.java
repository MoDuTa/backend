package com.moduta.mileage.application.rule.dto;

import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-MIL-01 마일리지 지급 기준 단건 결과. */
@Getter
@Builder
public class PayoutRuleResult {
    private final String ruleId;
    private final int minPayout;
    private final int maxPayout;
    private final int rideLimit;
    private final int dailyLimit;
    private final int monthlyLimit;
    private final @Nullable String changeReason;
    private final Instant effectiveAt;
}
