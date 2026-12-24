package com.moduta.billing.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Billing API 명세서 6장의 오류 코드. 구현한 API가 쓰는 코드부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum BillingErrorCode implements ErrorCode {
    BIL_INVALID_INPUT(400, "요청 값을 확인해 주세요."),
    BIL_FORBIDDEN(403, "권한이 없습니다."),
    BIL_INTERNAL_FORBIDDEN(403, "허용하지 않은 내부 호출입니다."),
    BIL_USAGE_NOT_FOUND(404, "사용 기록이 없습니다."),
    BIL_KEY_CONFLICT(409, "같은 요청 번호에 다른 내용이 들어왔습니다."),
    BIL_WITHDRAWAL_IN_PROGRESS(409, "탈퇴 처리 중에는 이용할 수 없습니다."),
    BIL_ARREARS_RESTRICTED(409, "미납 요금을 납부한 뒤 이용할 수 있습니다."),
    BIL_USAGE_RELEASED(409, "이미 해제된 대여 요청입니다."),
    BIL_PASS_NOT_USABLE(409, "쓸 수 있는 이용권이 없습니다."),
    BIL_PASS_EXPIRED(409, "이용권이 만료됐습니다."),
    BIL_PASS_REFUNDING(409, "환불 중인 이용권입니다.");

    private final int status;
    private final String message;
}
