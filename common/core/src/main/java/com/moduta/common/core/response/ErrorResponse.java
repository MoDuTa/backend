package com.moduta.common.core.response;

import com.moduta.common.core.error.ErrorCode;

/** 실패 응답 {@code {"code", "message", "requestId"}} */
public record ErrorResponse(String code, String message, String requestId) {

    public static ErrorResponse of(ErrorCode code, String message, String requestId) {
        return new ErrorResponse(code.name(), message, requestId);
    }
}
