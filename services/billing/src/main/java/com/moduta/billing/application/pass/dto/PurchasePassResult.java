package com.moduta.billing.application.pass.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-02 이용권 구매 및 발급. 주문의 지금 상태나, 조건이 바뀌었으면 새 조건만 담는다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PurchasePassResult {

    public static final String ORDERED = "ORDERED";
    public static final String TERMS_CHANGED = "TERMS_CHANGED";

    private final String result;

    /** 이번 요청으로 주문을 새로 만들었는지 */
    private final boolean isCreated;

    private final @Nullable String orderId;
    private final @Nullable String status;
    private final @Nullable Integer price;
    private final @Nullable String paymentId;

    /** 결제 번호를 아직 받지 못해 확인 중인지 */
    private final @Nullable Boolean isDelayGuided;

    private final @Nullable String passId;
    private final @Nullable String cancelReason;

    /** 조건이 바뀌었을 때만 있다 */
    private final @Nullable Long changeSeq;

    private final @Nullable Terms currentTerms;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Terms {
        private final int price;
        private final int rideMinutes;
        private final int validDays;
        private final int refundWindowDays;
        private final String partialRefund;
        private final boolean isOnSale;
    }
}
