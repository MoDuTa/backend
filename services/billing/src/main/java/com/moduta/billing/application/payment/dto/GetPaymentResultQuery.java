package com.moduta.billing.application.payment.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-08 결제별 청구 반영 결과 조회. 찾을 번호 세 가지 가운데 하나만 있다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetPaymentResultQuery {
    private final String userId;
    private final @Nullable String paymentId;
    private final @Nullable String orderId;

    /** 미납 결제 요청 번호 */
    private final @Nullable String arrearsPaymentId;
}
