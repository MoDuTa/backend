package com.moduta.rental.central.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Rent API 명세서 6장의 오류 코드. 구현한 API가 쓰는 코드부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum RentalErrorCode implements ErrorCode {
    RNT_INVALID_REQUEST(400, "입력값을 확인해 주세요"),
    RNT_PERIOD_TOO_LONG(400, "한 번에 1년까지 조회할 수 있습니다"),
    RNT_ACCESS_DENIED(403, "권한이 없습니다"),
    RNT_TENANT_MISMATCH(403, "이 지역의 자전거·대여가 아닙니다"),
    RNT_RIDE_NOT_FOUND(404, "이용 내역을 찾을 수 없습니다"),
    RNT_REQUEST_CONFLICT(409, "같은 번호로 다른 내용이 왔습니다"),
    RNT_HANDOVER_NOT_READY(409, "이미 기록한 검증과 종료 적용 번호가 다릅니다"),
    RNT_HANDOVER_SWITCHED(409, "이미 조회를 전환했습니다"),
    RNT_HANDOVER_NOT_VERIFIED(409, "통과한 검증이 없습니다"),
    RNT_DETAIL_NOT_SWITCHED(409, "상세를 지금 볼 수 없습니다. 잠시 후 다시 시도해 주세요"),
    RNT_TEMPORARILY_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요");

    private final int status;
    private final String message;
}
