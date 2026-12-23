package com.moduta.simulator.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SIM-17 부분·전체 취소 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CancelPaymentResponse {
    private final String refundId;
    private final String paymentId;
    private final String result;
    private final @Nullable String declineReason;
    private final int cancelAmount;
    private final @Nullable Integer canceledTotal;
    private final OffsetDateTime processedAt;
}
