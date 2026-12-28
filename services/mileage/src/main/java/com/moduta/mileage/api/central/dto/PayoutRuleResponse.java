package com.moduta.mileage.api.central.dto;

import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-MIL-01·02 마일리지 지급 기준 응답. */
@Getter
@Builder
public class PayoutRuleResponse {
    private final String ruleId;
    private final int minPayout;
    private final int maxPayout;
    private final int rideLimit;
    private final int dailyLimit;
    private final int monthlyLimit;
    private final @Nullable String changeReason;
    private final OffsetDateTime effectiveAt;
}
