package com.moduta.simulator.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-10 승인 기록. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MockPaymentResponse {
    private final String paymentId;
    private final int amount;
    private final String mockCard;
    private final String result;
    private final OffsetDateTime requestedAt;
    private final OffsetDateTime visibleAt;
    private final int canceledTotal;
}
