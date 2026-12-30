package com.moduta.payment.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-03 내 결제·환불 내역의 한 줄 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListMyPaymentsResponse {
    private final String paymentId;
    private final String sourceType;
    private final @Nullable String sourceId;
    private final @Nullable String productName;
    private final String tenantId;
    private final int amount;
    private final @Nullable Integer cardAmount;
    private final @Nullable Integer mileageAmount;
    private final @Nullable String legacyMethod;
    private final @Nullable String methodType;
    private final String status;

    @JsonProperty("isMock")
    private final boolean mock;

    private final OffsetDateTime createdAt;
    private final @Nullable OffsetDateTime closedAt;
    private final @Nullable String closedAtPrecision;
    private final List<Item> items;
    private final List<Refund> refunds;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final String paymentItemId;
        private final String itemType;
        private final String sourceItemId;
        private final int amount;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Refund {
        private final @Nullable String refundId;
        private final @Nullable String paymentItemId;
        private final int amount;
        private final @Nullable Integer cardCancelAmount;
        private final @Nullable Integer mileageRestoreAmount;
        private final String status;

        @JsonProperty("isMock")
        private final boolean mock;

        private final OffsetDateTime acceptedAt;
        private final @Nullable OffsetDateTime completedAt;
        private final @Nullable String completedAtPrecision;
    }
}
