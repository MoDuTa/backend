package com.moduta.fieldops.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** F-FOP-01·02 관리자 요청 오류. */
@Getter
@RequiredArgsConstructor
public enum FieldOpsErrorCode implements ErrorCode {
    FOP_INVALID_INPUT(400, "요청 형식을 확인해 주세요."),
    FOP_ACCESS_DENIED(403, "소속 지자체 관리자만 사용할 수 있습니다."),
    FOP_CENTER_NOT_FOUND(404, "센터를 찾을 수 없습니다."),
    FOP_CENTER_NOT_AVAILABLE(409, "사용 중지된 센터입니다."),
    FOP_REGION_DUPLICATED(409, "중복되거나 이미 배정된 권역입니다."),
    FOP_REGION_CODE_INVALID(400, "행정구역 코드와 활성 여부를 확인해 주세요."),
    FOP_AREA_UNAVAILABLE(503, "관할 기준표를 확인할 수 없습니다. 다시 시도해 주세요."),
    FOP_DRIVER_NOT_FOUND(404, "기사를 찾을 수 없습니다."),
    FOP_DRIVER_NOT_ASSIGNABLE(409, "중지되었거나 중지 처리 중인 기사입니다."),
    FOP_DRIVER_BUSY(409, "업무 종료와 적재 자전거 하차 후 변경해 주세요.");
    private final int status;
    private final String message;
}
