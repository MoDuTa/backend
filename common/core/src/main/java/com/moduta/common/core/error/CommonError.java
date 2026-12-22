package com.moduta.common.core.error;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 공통 모듈이 스스로 답하는 오류 상황. 응답에 나가는 코드는 {@link CommonErrorCodes}가 서비스에 맞게 정한다. */
@Getter
@RequiredArgsConstructor
public enum CommonError {
    INVALID_REQUEST(400, "입력값을 확인해 주세요."),
    INVALID_CURSOR(400, "목록을 처음부터 다시 조회해 주세요."),
    LOGIN_REQUIRED(401, "로그인이 필요합니다."),
    INTERNAL_AUTH_REQUIRED(401, "내부 인증이 필요합니다."),
    CALLER_NOT_ALLOWED(403, "이 요청을 보낼 수 없는 서비스입니다."),
    TENANT_MISMATCH(403, "대상 지자체가 맞지 않습니다."),
    NOT_FOUND(404, "요청한 대상을 찾을 수 없습니다."),
    KEY_CONFLICT(409, "같은 요청 번호에 다른 내용이 들어왔습니다."),
    SERVICE_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요."),
    INTERNAL_ERROR(500, "요청을 처리하지 못했습니다.");

    private final int status;
    private final String message;
}
