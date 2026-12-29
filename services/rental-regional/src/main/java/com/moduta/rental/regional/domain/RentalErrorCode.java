package com.moduta.rental.regional.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Rent API 명세서 6장의 오류 코드. 구현한 API가 쓰는 코드부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum RentalErrorCode implements ErrorCode {
    RNT_INVALID_REQUEST(400, "입력값을 확인해 주세요"),
    RNT_TOO_MANY_ITEMS(400, "번호는 한 번에 100개까지입니다"),
    RNT_DEVICE_SIGNATURE_INVALID(401, "단말 서명이 맞지 않습니다"),
    RNT_ACCESS_DENIED(403, "권한이 없습니다"),
    RNT_TENANT_MISMATCH(403, "이 지역의 자전거·대여가 아닙니다"),
    RNT_BIKE_NOT_FOUND(404, "자전거 번호를 다시 확인해 주세요"),
    RNT_RENTAL_NOT_FOUND(404, "대여를 찾을 수 없습니다"),
    RNT_RIDE_NOT_FOUND(404, "이용 내역을 찾을 수 없습니다"),
    RNT_REQUEST_CONFLICT(409, "같은 번호로 다른 내용이 왔습니다"),
    RNT_TEMPORARILY_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요");

    private final int status;
    private final String message;
}
