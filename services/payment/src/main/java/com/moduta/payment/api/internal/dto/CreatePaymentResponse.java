package com.moduta.payment.api.internal.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-07 결제 생성 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CreatePaymentResponse {
    private final String paymentId;
    private final String sourceType;
    private final String sourceId;
    private final String userId;
    private final String tenantId;
    private final String status;
    private final OffsetDateTime expiresAt;
    private final @Nullable OffsetDateTime closedAt;
    private final List<Item> items;
    private final @Nullable Long mileageLastSeq;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final String paymentItemId;
        private final String itemType;
        private final String sourceItemId;
        private final int amount;
        private final @Nullable Integer cardAmount;
        private final @Nullable Integer mileageAmount;
    }
}
