package com.moduta.bike.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** F-BIK-01·02·10 자전거 등록, 조회·수정과 지역 상태 오류. */
@Getter
@RequiredArgsConstructor
public enum BikeError implements ErrorCode {
    BIK_INVALID_REQUEST(400, "요청 항목과 형식을 확인해 주세요."),
    BIK_INVALID_BIKE_TYPE(400, "일반형 또는 전기형을 선택해 주세요."),
    BIK_INVALID_CURSOR(400, "첫 페이지부터 다시 조회해 주세요."),
    BIK_IMMUTABLE_FIELD(400, "자전거 종류만 수정할 수 있습니다."),
    BIK_ACCESS_DENIED(403, "해당 지역에서 이 작업을 할 수 없습니다."),
    BIK_NOT_FOUND(404, "대상을 찾을 수 없습니다."),
    BIK_KEY_CONFLICT(409, "처음 요청한 내용과 다릅니다."),
    BIK_TYPE_CONFLICT(409, "자전거 종류가 변경되었습니다."),
    BIK_REGISTRATION_BLOCKED(409, "현재 자전거를 등록할 수 없습니다."),
    BIK_TENANT_UNAVAILABLE(503, "지자체 정보를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");

    private final int status;
    private final String message;

    @Override
    public boolean isFinal() {
        return this == BIK_REGISTRATION_BLOCKED;
    }
}
