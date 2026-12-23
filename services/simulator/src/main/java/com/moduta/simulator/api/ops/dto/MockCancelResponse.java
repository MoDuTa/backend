package com.moduta.simulator.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SIM-10 취소 기록. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MockCancelResponse {
    private final String refundId;
    private final String paymentId;
    private final int cancelAmount;
    private final String result;
    private final @Nullable String declineReason;
    private final OffsetDateTime processedAt;
}
