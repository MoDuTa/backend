package com.moduta.billing.application.payment.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-08 결제별 청구 반영 결과 조회. 결제 시도 하나에 저장된 반영 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentResult {

    public static final String PASS_PURCHASE = "PASS_PURCHASE";
    public static final String ARREARS_PAYMENT = "ARREARS_PAYMENT";

    /** payment의 원 업무 종류와 같은 값 */
    private final String sourceType;

    /** 구매 주문 번호 또는 미납 결제 요청 번호 */
    private final String sourceId;

    private final PaymentApplyStatus applyStatus;
    private final @Nullable String paymentId;

    /** 구매 주문만. 발급 전이거나 취소됐어도 있다(D-BIL-58) */
    private final @Nullable String productName;

    /** 구매 주문을 반영했을 때만 있다 */
    private final @Nullable String passId;

    /** 미납 결제 요청만. 반영하지 않았으면 0 */
    private final @Nullable Integer paidArrearsCount;

    private final Boolean isRentalRestricted;
}
