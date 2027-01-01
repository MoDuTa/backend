package com.moduta.billing.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-10 결제별 청구 반영 결과 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetPaymentResultResponse {
    private final String sourceType;
    private final String sourceId;
    private final String applyStatus;
    private final @Nullable String paymentId;
    private final @Nullable String productName;
    private final @Nullable String passId;
    private final @Nullable Integer paidArrearsCount;

    private final Boolean isRentalRestricted;
}
