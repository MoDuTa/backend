package com.moduta.report.domain.report;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Report API 명세서 6장 오류 코드 전체. */
@Getter
@RequiredArgsConstructor
public enum ReportErrorCode implements ErrorCode {
    RPT_INVALID_INPUT(400, "입력 항목을 확인해 주세요."),
    RPT_TENANT_MISMATCH(400, "신고 대상의 지자체가 맞지 않습니다."),
    RPT_INVALID_PERIOD(400, "조회 기간을 확인해 주세요."),
    RPT_SESSION_TYPE_INVALID(403, "신고할 수 없는 로그인 상태입니다."),
    RPT_WITHDRAWING_NOT_ALLOWED(403, "탈퇴 처리 중에는 반납 확인 실패 신고만 할 수 있습니다."),
    RPT_REPORTER_MISMATCH(403, "본인의 대여만 신고할 수 있습니다."),
    RPT_FORBIDDEN(403, "권한이 없습니다."),
    RPT_TENANT_ENDED(403, "운영이 종료된 지자체입니다. 남은 신고는 중앙 MASTER가 처리합니다."),
    RPT_TENANT_NOT_ENDED(403, "운영 종료가 확정되지 않은 지자체입니다."),
    RPT_REGION_MISMATCH(403, "대상 지자체가 이 지역이 아닙니다."),
    RPT_REPORT_NOT_FOUND(404, "신고를 조회할 수 없습니다."),
    RPT_BIKE_NOT_REGISTERED(404, "등록되지 않은 자전거입니다. 번호를 다시 확인해 주세요."),
    RPT_NO_REPORTABLE_RENTAL(409, "신고할 수 있는 대여가 없습니다."),
    RPT_DUPLICATE_REPORT(409, "이미 접수된 신고가 있습니다."),
    RPT_REQUEST_KEY_CONFLICT(409, "이전 요청과 내용이 다릅니다."),
    RPT_DECISION_NOT_ALLOWED(409, "이 신고에는 할 수 없는 결정입니다."),
    RPT_REPLY_NOT_ALLOWED(409, "종결된 신고의 답변은 고칠 수 없습니다."),
    RPT_VERSION_CONFLICT(409, "다른 담당자가 먼저 변경했습니다."),
    RPT_DECISION_IN_PROGRESS(409, "앞선 결정의 결과를 확인하고 있습니다."),
    RPT_DECISION_ALREADY_ACCEPTED(409, "이미 처리 결정이 반영된 신고입니다.");

    private final int status;
    private final String message;
}
