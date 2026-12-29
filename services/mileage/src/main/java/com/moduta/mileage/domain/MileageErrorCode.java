package com.moduta.mileage.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 마일리지 서비스 오류 코드(Mileage_API명세서 6장). */
@Getter
@RequiredArgsConstructor
public enum MileageErrorCode implements ErrorCode {
    MIL_INVALID_REQUEST(400, "입력 형식이 올바르지 않습니다."),
    MIL_PERIOD_INVALID(400, "조회 기간을 다시 선택해 주세요."),
    MIL_RULE_RANGE_INVALID(400, "지급 기준의 허용 범위를 확인해 주세요."),
    MIL_BUDGET_AMOUNT_INVALID(400, "금액을 0 이상의 정수로 입력해 주세요."),
    MIL_TARGET_MONTH_INVALID(400, "이번 달 예산만 조정할 수 있습니다."),
    MIL_FISCAL_YEAR_INVALID(400, "지난 회계연도의 총예산은 바꿀 수 없습니다."),
    MIL_STATION_LIST_INVALID(400, "대여소는 한 지자체의 1~200곳(안)까지 조회할 수 있습니다."),
    MIL_MIGRATION_INPUT_INVALID(400, "이관 요청의 입력값이 올바르지 않습니다."),
    MIL_RESULT_QUERY_INVALID(400, "요청 종류와 번호 목록(100개(안) 이하)을 확인해 주세요."),
    MIL_IDEMPOTENCY_KEY_MISMATCH(400, "멱등 키가 요청 본문의 번호와 다릅니다."),
    MIL_FORBIDDEN(403, "권한이 없습니다."),
    MIL_TENANT_NOT_FOUND(404, "지자체를 찾을 수 없습니다."),
    MIL_MIGRATION_NOT_FOUND(404, "이관 내역을 찾을 수 없습니다."),
    MIL_RULE_CHANGED(409, "다른 저장이 먼저 반영됐습니다. 다시 조회해 주세요."),
    MIL_BUDGET_CHANGED(409, "다른 저장이 먼저 반영됐습니다. 다시 조회해 주세요."),
    MIL_TENANT_ENDED(409, "예산 배정 대상 지자체가 아닙니다."),
    MIL_BUDGET_BELOW_PAID(409, "이번 달 이미 지급한 금액보다 작게 줄일 수 없습니다."),
    MIL_BUDGET_NOT_READY(409, "아직 배정을 준비하고 있습니다. 잠시 후 다시 시도해 주세요."),
    MIL_UNALLOCATED_EXCEEDED(409, "미배정 남은 예산을 넘습니다."),
    MIL_BALANCE_INSUFFICIENT(409, "사용할 수 있는 마일리지가 부족합니다."),
    MIL_PAYMENT_CLOSED(409, "이미 끝난 결제입니다."),
    MIL_HOLD_SEQ_STALE(409, "더 나중의 승인 요청이 이미 반영됐습니다."),
    MIL_HOLD_CONFLICT(409, "같은 요청 차수에 다른 내용이 왔습니다."),
    MIL_USER_WITHDRAWN(409, "탈퇴한 이용자입니다."),
    MIL_MIGRATION_REQUEST_CONFLICT(409, "이전 요청과 내용이 다릅니다.");

    private final int status;
    private final String message;
}
