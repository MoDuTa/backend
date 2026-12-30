package com.moduta.fieldops.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** F-FOP-01~13 현장 작업 오류 코드. */
@Getter
@RequiredArgsConstructor
public enum FieldOpsErrorCode implements ErrorCode {
    FOP_INVALID_INPUT(400, "요청 형식을 확인해 주세요."),
    FOP_INTERNAL_AUTH_REQUIRED(401, "내부 호출 인증이 필요합니다."),
    FOP_ACCESS_DENIED(403, "이 작업을 할 권한이 없습니다."),
    FOP_TENANT_MISMATCH(403, "이 지자체를 처리할 수 없습니다."),
    FOP_CENTER_NOT_FOUND(404, "센터를 찾을 수 없습니다."),
    FOP_CENTER_NOT_AVAILABLE(409, "사용 중지된 센터입니다."),
    FOP_REGION_DUPLICATED(409, "중복되거나 이미 배정된 권역입니다."),
    FOP_REGION_CODE_INVALID(400, "행정구역 코드와 활성 여부를 확인해 주세요."),
    FOP_AREA_UNAVAILABLE(503, "관할 기준표를 확인할 수 없습니다. 다시 시도해 주세요."),
    FOP_DRIVER_NOT_FOUND(404, "기사를 찾을 수 없습니다."),
    FOP_DRIVER_NOT_ASSIGNABLE(409, "중지되었거나 중지 처리 중인 기사입니다."),
    FOP_DRIVER_BUSY(409, "업무 종료와 적재 자전거 하차 후 변경해 주세요."),
    FOP_SESSION_NOT_FOUND(404, "업무 세션을 찾을 수 없습니다."),
    FOP_CENTER_NOT_ASSIGNED(409, "소속 센터가 배정되지 않았습니다. 관리자에게 문의해 주세요."),
    FOP_DRIVER_LOCKED(409, "계정 중지 처리 중이라 업무를 시작할 수 없습니다."),
    FOP_TENANT_NOT_OPERATING(409, "준비 또는 운영 중인 지자체가 아닙니다."),
    FOP_DEPARTURE_TIME_INVALID(400, "재배치 출발 시간은 중복 없이 HH:mm 형식으로 1개 이상 입력해 주세요."),
    FOP_DEPARTURE_TIME_NOT_CONFIGURED(409, "지자체 재배치 출발 시간이 설정되지 않았습니다. 관리자에게 문의해 주세요."),
    FOP_BEFORE_DEPARTURE_TIME(409, "당일 첫 재배치 출발 시각 30분 전 이전에는 업무를 시작할 수 없습니다."),
    FOP_VISIT_NOT_COMPLETED(409, "작업 중인 대여소가 있습니다. 대여소 작업 완료를 먼저 눌러 주세요."),
    FOP_SCAN_PENDING(409, "확인 중인 스캔이 있습니다. 잠시 뒤 다시 시도해 주세요."),
    FOP_BIKE_OTHER_TENANT(403, "다른 지자체의 자전거입니다."),
    FOP_VISIT_NOT_FOUND(404, "방문을 찾을 수 없습니다."),
    FOP_LOAD_LIMIT_EXCEEDED(409, "적재 한도(15대)를 넘습니다."),
    FOP_SESSION_NOT_ACTIVE(409, "업무 시작 뒤에 할 수 있습니다."),
    FOP_VISIT_NOT_PLANNED(409, "건너뛸 수 없는 방문입니다. 방문 순서를 새로 고쳐 주세요."),
    FOP_VISIT_CANCELED(409, "취소된 대여소입니다. 다음 목적지로 이동해 주세요."),
    FOP_OTHER_VISIT_WORKING(409, "이전 대여소 작업이 완료되었나요? 완료한 뒤 스캔해 주세요."),
    FOP_BIKE_SCAN_PENDING(409, "이 자전거의 스캔을 확인하고 있습니다."),
    FOP_SCAN_KEY_CONFLICT(409, "스캔 정보가 맞지 않습니다. 다시 스캔해 주세요."),
    FOP_BROKEN_BIKE_NOT_DEPLOYABLE(409, "고장 자전거는 대여소에 배치할 수 없습니다. 센터에 하차해 주세요."),
    FOP_BIKE_NOT_CARRIED(409, "싣고 있는 자전거가 아닙니다."),
    FOP_CENTER_MISMATCH(409, "소속 센터에서만 할 수 있습니다."),
    FOP_VISIT_NOT_WORKING(409, "작업 중인 방문이 아닙니다."),
    FOP_TASK_BIKE_NOT_FOUND(404, "이 방문의 회수 대상 자전거가 아닙니다."),
    FOP_BIKE_ALREADY_RECOVERED(409, "이미 회수한 자전거입니다."),
    FOP_IDEMPOTENCY_CONFLICT(409, "같은 요청 번호로 다른 내용을 보냈습니다.");
    private final int status;
    private final String message;
}
