package com.moduta.rental.regional.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Rent API 명세서 6장의 오류 코드. 구현한 API가 쓰는 코드부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum RentalErrorCode implements ErrorCode {
    RNT_INVALID_REQUEST(400, "입력값을 확인해 주세요"),
    RNT_DEVICE_SIGNATURE_INVALID(401, "단말 서명이 맞지 않습니다"),
    RNT_BIKE_NOT_FOUND(404, "자전거 번호를 다시 확인해 주세요");

    private final int status;
    private final String message;
}
