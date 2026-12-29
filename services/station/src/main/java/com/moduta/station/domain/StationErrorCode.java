package com.moduta.station.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** F-STN-01·02·03·11·12 대여소 조회·변경과 관할 검증 오류. */
@Getter
@RequiredArgsConstructor
public enum StationErrorCode implements ErrorCode {
    STN_IMPORT_CONFLICT(409, "기존 작업과 요청 내용이 다릅니다."),
    STN_IMPORT_UNAVAILABLE(503, "등록 작업을 확인할 수 없습니다."),
    STN_RESULT_CURSOR_CHANGED(409, "첫 페이지부터 다시 조회해 주세요."),
    STN_RESUME_UNAVAILABLE(409, "미등록 행과 이전 실행 결과를 확인해 주세요."),
    STN_INVALID_INPUT(400, "요청 항목과 형식을 확인해 주세요."),
    STN_QUERY_REQUIRED(400, "대여소 이름을 입력해 주세요."),
    STN_SNAPSHOT_LIMIT(400, "대여소는 최대 500곳씩 요청해 주세요."),
    STN_INVALID_AREA(400, "관할 자치구와 행정동 코드를 함께 확인해 주세요."),
    STN_FORBIDDEN(403, "해당 대여소를 관리할 권한이 없습니다."),
    STN_MAP_HIDDEN(404, "현재 지도에서 볼 수 없는 지역입니다."),
    STN_PUBLIC_STATION_NOT_FOUND(404, "공개된 대여소를 찾을 수 없습니다."),
    STN_STATION_NOT_FOUND(404, "해당 대여소를 찾을 수 없습니다."),
    STN_INSPECTION_NOT_FOUND(404, "해당 대여소의 점검 건을 찾을 수 없습니다."),
    STN_INSPECTION_CLOSED(409, "이미 종료한 점검입니다."),
    STN_KEY_CONFLICT(409, "같은 등록 요청 번호에 다른 내용이 들어왔습니다."),
    STN_CHANGE_NOT_ALLOWED(409, "현재 상태에서는 변경할 수 없습니다."),
    STN_VERSION_CONFLICT(409, "대여소 정보가 바뀌었습니다. 상세 화면을 다시 확인해 주세요."),
    STN_LAST_RETURN_STATION(409, "관내에 다른 반납 가능 대여소가 필요합니다."),
    STN_EMERGENCY_NOT_ALLOWED(409, "지자체의 운영 중지 적용 여부와 마지막 반납처를 확인해 주세요."),
    STN_REGISTRATION_BLOCKED(409, "현재 이 지자체에는 대여소를 등록할 수 없습니다."),
    STN_TENANT_UNAVAILABLE(503, "지자체 상태를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    STN_MAP_UNAVAILABLE(503, "선택한 지역을 조회할 수 없습니다."),
    STN_SNAPSHOT_UNAVAILABLE(503, "대여소 원본을 조회할 수 없습니다."),
    STN_AREA_UNAVAILABLE(503, "관할 행정구역 기준표를 확인할 수 없습니다.");

    private final int status;
    private final String message;
}
