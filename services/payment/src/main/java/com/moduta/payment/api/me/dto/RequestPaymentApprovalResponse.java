package com.moduta.payment.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-01 결제 승인 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RequestPaymentApprovalResponse {
    private final String paymentId;
    private final String status;
    private final @Nullable String pendingReason;
    private final int amount;
    private final int cardAmount;
    private final int mileageAmount;
    private final OffsetDateTime expiresAt;
    private final @Nullable OffsetDateTime closedAt;
}
