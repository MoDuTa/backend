package com.moduta.billing.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-02 이용권 구매 요청 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PurchasePassResponse {
    private final String result;
    private final @Nullable String orderId;
    private final @Nullable String status;
    private final @Nullable Integer price;
    private final @Nullable String paymentId;

    private final @Nullable Boolean isDelayGuided;

    private final @Nullable String passId;
    private final @Nullable String cancelReason;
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

        @JsonProperty("isOnSale")
        private final boolean onSale;
    }
}
