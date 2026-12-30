package com.moduta.payment.application.payment.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-03 내 결제·환불 내역 조회. 결제 한 건. 기존 서비스 결제에 없는 값은 0이나 빈 값이 아니라 null이다(D-PAY-29). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListedPaymentResult {
    private final String paymentId;
    private final String sourceType;
    private final @Nullable String sourceId;

    /** 기존 서비스 결제만 있다. 모두타 결제의 이름은 앱이 billing에서 받는다(D-PAY-23). */
    private final @Nullable String productName;

    private final String tenantId;
    private final int amount;
    private final @Nullable Integer cardAmount;
    private final @Nullable Integer mileageAmount;
    private final @Nullable String legacyMethod;
    private final @Nullable String methodType;
    private final String status;
    private final boolean isMock;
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
        private final boolean isMock;
        private final OffsetDateTime acceptedAt;
        private final @Nullable OffsetDateTime completedAt;
        private final @Nullable String completedAtPrecision;
    }
}
