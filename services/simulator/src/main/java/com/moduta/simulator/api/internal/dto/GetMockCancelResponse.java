package com.moduta.simulator.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SIM-19 취소 확인 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetMockCancelResponse {
    private final String refundId;
    private final String result;
    private final @Nullable String paymentId;
    private final @Nullable Integer cancelAmount;
    private final @Nullable String declineReason;
    private final @Nullable OffsetDateTime processedAt;
}
