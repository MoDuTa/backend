package com.moduta.billing.application.arrears.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 미납 결제 요청의 지금 상태. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ArrearsPaymentResult {
    private final String arrearsPaymentId;
    private final String tenantId;
    private final String status;
    private final int totalAmount;
    private final List<Item> items;

    /** 결제 생성의 답을 받지 못했으면 null */
    private final @Nullable String paymentId;

    /** 확인 중으로 안내하는지 */
    private final Boolean isDelayGuided;

    private final @Nullable String endReason;

    /** 이번 요청으로 시도를 만들었는지 */
    private final boolean isCreated;

    /** 담은 미납 하나와 낼 금액(원) */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final String arrearsId;
        private final int amount;
    }
}
