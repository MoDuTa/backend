package com.moduta.bike.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 자전거 관리·단말·사본 대조와 지역 상태 오류. */
@Getter
@RequiredArgsConstructor
public enum BikeError implements ErrorCode {
    BIK_IMPORT_CONFLICT(409, "기존 묶음 또는 재개 요청과 다릅니다."),
    BIK_IMPORT_BLOCKED(409, "운영 종료로 등록이 차단됐습니다."),
    BIK_BATCH_TOO_LARGE(400, "5,000행 이하로 요청해 주세요."),
    BIK_IMPORT_UNAVAILABLE(503, "등록 상태를 확인할 수 없습니다."),
    BIK_RESUME_UNAVAILABLE(409, "재개할 수 없는 행입니다."),
    BIK_RESULT_CHANGED(409, "결과가 변경됐습니다. 처음부터 조회해 주세요."),
    BIK_TASK_MISMATCH(409, "정비 작업 정보를 확인해 주세요."),
    BIK_SUBMISSION_CONFLICT(409, "제출 번호와 처리 상태를 확인해 주세요."),
    BIK_INVALID_SELECTION(409, "점검 사유를 다시 확인해 주세요."),
    BIK_CENTER_CONFLICT(409, "정비센터 정보를 다시 조회해 주세요."),
    BIK_INVALID_REQUEST(400, "요청 항목과 형식을 확인해 주세요."),
    BIK_INVALID_BIKE_TYPE(400, "일반형 또는 전기형을 선택해 주세요."),
    BIK_INVALID_CURSOR(400, "첫 페이지부터 다시 조회해 주세요."),
    BIK_IMMUTABLE_FIELD(400, "자전거 종류만 수정할 수 있습니다."),
    BIK_ACCESS_DENIED(403, "해당 지역에서 이 작업을 할 수 없습니다."),
    BIK_NOT_FOUND(404, "대상을 찾을 수 없습니다."),
    BIK_TOO_MANY_BIKES(400, "자전거를 500대 이하로 나눠 주세요."),
    BIK_INTERNAL_AUTH_REQUIRED(401, "내부 인증이 필요합니다."),
    BIK_SNAPSHOT_UNAVAILABLE(503, "사본 대조 자료를 읽을 수 없습니다."),
    BIK_SETUP_FAILED(409, "단말에 식별번호를 다시 설정해 주세요."),
    BIK_KEY_REVOKED(409, "사용이 중단된 공개키입니다."),
    BIK_BINDING_CONFLICT(409, "최신 단말 연결을 확인해 주세요."),
    BIK_PREVIOUS_KEY_ACTIVE(409, "이전 키 만료 시각부터 다시 교체할 수 있습니다."),
    BIK_KEY_CONFLICT(409, "처음 요청한 내용과 다릅니다."),
    BIK_TYPE_CONFLICT(409, "자전거 종류가 변경되었습니다."),
    BIK_REGISTRATION_BLOCKED(409, "현재 자전거를 등록할 수 없습니다."),
    BIK_TENANT_UNAVAILABLE(503, "지자체 정보를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");

    private final int status;
    private final String message;

    @Override
    public boolean isFinal() {
        return switch (this) {
            case BIK_REGISTRATION_BLOCKED,
                    BIK_BINDING_CONFLICT,
                    BIK_KEY_REVOKED,
                    BIK_PREVIOUS_KEY_ACTIVE,
                    BIK_NOT_FOUND -> true;
            default -> false;
        };
    }
}
