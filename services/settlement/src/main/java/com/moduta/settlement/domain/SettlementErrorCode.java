package com.moduta.settlement.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Settlement API 명세서 6장의 오류 코드 */
@Getter
@RequiredArgsConstructor
public enum SettlementErrorCode implements ErrorCode {
    SET_INVALID_MONTH_RANGE(400, "조회 기간은 12개월 이내로 선택해 주세요."),
    SET_INVALID_FILTER(400, "조회 조건을 확인해 주세요."),
    SET_INVALID_CURSOR(400, "목록을 처음부터 다시 조회해 주세요."),
    SET_FORBIDDEN(403, "조회 권한이 없습니다.");

    private final int status;
    private final String message;
}
