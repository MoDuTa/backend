package com.moduta.payment.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Payment API 명세서 6장의 오류 코드. 구현한 API가 쓰는 코드부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum PaymentErrorCode implements ErrorCode {
    PAY_INVALID_INPUT(400, "입력 값을 확인해 주세요."),
    PAY_MILEAGE_EXCEEDS_AMOUNT(400, "마일리지 사용액이 결제 금액보다 큽니다."),
    PAY_MOCK_CARD_REQUIRED(400, "결제할 카드를 골라 주세요."),
    PAY_PERIOD_INVALID(400, "조회 기간을 확인해 주세요."),
    PAY_CURSOR_INVALID(400, "처음부터 다시 조회해 주세요."),
    PAY_TOO_MANY_IDS(400, "한 번에 조회할 수 있는 건수를 넘었습니다."),
    PAY_AMOUNT_NOT_POSITIVE(400, "결제 금액은 0원보다 커야 합니다."),
    PAY_IDEMPOTENCY_KEY_MISMATCH(400, "요청 번호가 맞지 않습니다."),
    PAY_INTERNAL_FORBIDDEN(403, "이 API를 부를 수 없는 서비스입니다."),
    PAY_TENANT_MISMATCH(403, "요청한 지자체가 맞지 않습니다."),
    PAY_PAYMENT_NOT_FOUND(404, "결제를 찾을 수 없습니다."),
    PAY_PAYMENT_ITEM_NOT_FOUND(404, "결제 항목을 찾을 수 없습니다."),
    PAY_PAYMENT_EXPIRED(409, "결제 시간이 지났습니다. 처음부터 다시 진행해 주세요."),
    PAY_APPROVAL_IN_PROGRESS(409, "결제를 확인하고 있습니다. 잠시만 기다려 주세요."),
    PAY_SOURCE_CONFLICT(409, "이전 요청과 내용이 다릅니다."),
    PAY_PAYMENT_NOT_SUCCEEDED(409, "성공한 결제만 환불할 수 있습니다."),
    PAY_REFUND_EXCEEDS_BALANCE(409, "환불할 수 있는 금액을 넘었습니다."),
    PAY_REFUND_REASON_CONFLICT(409, "이전 환불 요청과 내용이 다릅니다."),
    PAY_MIGRATED_PAYMENT_CONFLICT(409, "이미 저장한 내용과 다릅니다.");

    private final int status;
    private final String message;
}
