package com.moduta.billing.api.me.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-07 미납 요금 납부 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PayArrearsResponse {
    private final String arrearsPaymentId;
    private final String tenantId;
    private final String status;
    private final int totalAmount;
    private final List<Item> items;
    private final @Nullable String paymentId;

    private final Boolean isDelayGuided;

    private final @Nullable String endReason;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final String arrearsId;
        private final int amount;
    }
}
