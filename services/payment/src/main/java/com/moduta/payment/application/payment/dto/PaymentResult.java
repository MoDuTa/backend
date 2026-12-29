package com.moduta.payment.application.payment.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 결제와 그 항목. billing에 답하는 값(API-PAY-07)과 EV-PAY-01에 담는 값이 같다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentResult {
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

    /** 수단별 금액은 승인 요청에서 나누기 전이면 null */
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
