package com.moduta.billing.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Billing API 명세서 6장의 오류 코드. 구현한 API가 쓰는 코드부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum BillingErrorCode implements ErrorCode {
    BIL_INVALID_INPUT(400, "요청 값을 확인해 주세요."),
    BIL_TENANT_REQUIRED(400, "지자체를 선택해 주세요."),
    BIL_TOO_MANY_IDS(400, "한 번에 물을 수 있는 수를 넘었습니다."),
    BIL_FORBIDDEN(403, "권한이 없습니다."),
    BIL_INTERNAL_FORBIDDEN(403, "허용하지 않은 내부 호출입니다."),
    BIL_OPERATOR_NOT_ALLOWED(403, "이 업무를 처리할 수 없습니다. 배정을 확인해 주세요."),
    BIL_USER_NOT_FOUND(404, "이용자를 찾을 수 없습니다."),
    BIL_USAGE_NOT_FOUND(404, "사용 기록이 없습니다."),
    BIL_PASS_NOT_FOUND(404, "이용권을 찾을 수 없습니다."),
    BIL_ATTEMPT_NOT_FOUND(404, "결제 요청을 찾을 수 없습니다."),
    BIL_CASE_NOT_FOUND(404, "확인 업무를 찾을 수 없습니다."),
    BIL_KEY_CONFLICT(409, "같은 요청 번호에 다른 내용이 들어왔습니다."),
    BIL_WITHDRAWAL_IN_PROGRESS(409, "탈퇴 처리 중에는 이용할 수 없습니다."),
    BIL_ARREARS_RESTRICTED(409, "미납 요금을 납부한 뒤 이용할 수 있습니다."),
    BIL_PASS_ALREADY_OWNED(409, "이미 이용권이 있습니다."),
    BIL_ORDER_PENDING(409, "진행 중인 구매가 있습니다."),
    BIL_PRODUCT_NOT_AVAILABLE(409, "지금 살 수 없는 상품입니다."),
    BIL_TENANT_NOT_PURCHASABLE(409, "이 지자체에서는 지금 이용권을 살 수 없습니다."),
    BIL_PASS_NOT_REFUNDABLE(409, "환불할 수 없는 이용권입니다."),
    BIL_SUCCESSION_PASS_NOT_REFUNDABLE(409, "승계 이용권은 기존 운영기관에 문의해 주세요."),
    BIL_PASS_IN_USE(409, "대여가 끝난 뒤 환불할 수 있습니다."),
    BIL_ARREARS_INVALID_TARGET(409, "미납 목록이 바뀌었습니다. 새로고침해 주세요."),
    BIL_ARREARS_PAYMENT_IN_PROGRESS(409, "결제 확인 중인 미납이 포함돼 있습니다."),
    BIL_CASE_CLOSED(409, "이미 끝난 업무입니다."),
    BIL_ASSIGN_SEQ_CONFLICT(409, "배정이 바뀌었습니다. 다시 조회해 주세요."),
    BIL_OPERATOR_NOT_ACTIVE(409, "배정할 수 없는 담당 계정입니다."),
    BIL_CASE_TYPE_MISMATCH(409, "이 업무에는 쓸 수 없는 처리입니다."),
    BIL_DIFF_REFUND_NOT_FAILED(409, "앞 환불 결과가 확정되지 않았습니다."),
    BIL_ATTEMPT_SEQ_CONFLICT(409, "환불 시도가 바뀌었습니다. 다시 조회해 주세요."),
    BIL_USAGE_RELEASED(409, "이미 해제된 대여 요청입니다."),
    BIL_PASS_NOT_USABLE(409, "쓸 수 있는 이용권이 없습니다."),
    BIL_PASS_EXPIRED(409, "이용권이 만료됐습니다."),
    BIL_PASS_REFUNDING(409, "환불 중인 이용권입니다."),
    BIL_SUCCESSION_CONTENT_MISMATCH(409, "같은 번호나 같은 원본에 다른 내용이 들어왔습니다."),
    BIL_SUCCESSION_CLOSED(409, "운영이 종료된 지자체입니다. 저장 결과 조회만 할 수 있습니다."),
    BIL_TENANT_COPY_MISSING(503, "잠시 후 다시 시도해 주세요.");

    private final int status;
    private final String message;
}
