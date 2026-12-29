package com.moduta.statistics.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 통계 서비스 오류 코드(Statistics_API명세서 6장). */
@Getter
@RequiredArgsConstructor
public enum StatisticsErrorCode implements ErrorCode {
    STT_INVALID_PERIOD(400, "조회 기간은 최대 1년, 오늘까지 입력할 수 있습니다."),
    STT_INVALID_INPUT(400, "입력 형식이 올바르지 않습니다."),
    STT_FORBIDDEN(403, "조회 권한이 없습니다."),
    STT_TENANT_NOT_FOUND(404, "지자체를 찾을 수 없습니다.");

    private final int status;
    private final String message;
}
