package com.moduta.billing.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-01 이용권 구매 가능 여부 확인 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CheckPurchaseEligibilityResponse {
    private final String tenantId;
    private final String productId;

    @JsonProperty("isPurchasable")
    private final boolean purchasable;

    private final List<String> blockReasons;
    private final @Nullable Long changeSeq;
    private final @Nullable String productName;
    private final @Nullable Integer price;
    private final @Nullable Integer rideMinutes;
    private final @Nullable Integer validDays;
    private final @Nullable Integer refundWindowDays;
    private final @Nullable String partialRefund;

    /** 여러 건을 더한 합계라 10진 문자열이다(API 명세서 1.2). */
    private final @Nullable String unpaidTotal;
}
