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
    RNT_RIDE_NOT_FOUND(404, "이용 내역을 찾을 수 없습니다"),
    RNT_DETAIL_NOT_SWITCHED(409, "상세를 지금 볼 수 없습니다. 잠시 후 다시 시도해 주세요"),
    RNT_TEMPORARILY_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요");

    private final int status;
    private final String message;
}
