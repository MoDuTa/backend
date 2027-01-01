package com.moduta.prediction.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 예측 API 명세서 6장의 오류 코드. 구현한 API가 쓰는 코드부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum PredictionErrorCode implements ErrorCode {
    PRD_INVALID_INPUT(400, "입력을 확인해 주세요."),
    PRD_INVALID_PERIOD(400, "조회 시작이 끝보다 늦습니다."),
    PRD_FORBIDDEN(403, "이 조회를 쓸 권한이 없습니다."),
    PRD_TENANT_MISMATCH(403, "이 지자체를 조회할 수 없습니다."),
    PRD_SERVICE_UNAVAILABLE(503, "잠시 후 다시 확인해 주세요.");

    private final int status;
    private final String message;
}
