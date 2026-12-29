package com.moduta.payment.application.payment.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-04 지자체 결제 내역 조회. 결제 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TenantPaymentResult {
    private final String paymentId;
    private final String userId;
    private final String sourceType;
    private final String itemType;
    private final int itemCount;
    private final int amount;
    private final int cardAmount;
    private final int mileageAmount;
    private final String status;
    private final boolean isMock;
    private final OffsetDateTime createdAt;
    private final @Nullable OffsetDateTime closedAt;
}
