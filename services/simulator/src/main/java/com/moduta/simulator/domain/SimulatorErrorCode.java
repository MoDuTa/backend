package com.moduta.simulator.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Simulator API 명세서 6장의 오류 코드. 구현한 API가 쓰는 코드부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum SimulatorErrorCode implements ErrorCode {
    SIM_INVALID_REQUEST(400, "요청 값이 올바르지 않습니다."),
    SIM_INTERNAL_AUTH_REQUIRED(401, "내부 인증이 필요합니다."),
    SIM_PAYMENT_MISMATCH(409, "같은 결제 번호의 처음 요청과 내용이 다릅니다."),
    SIM_CANCEL_MISMATCH(409, "같은 환불 번호의 처음 요청과 내용이 다릅니다.");

    private final int status;
    private final String message;
}
