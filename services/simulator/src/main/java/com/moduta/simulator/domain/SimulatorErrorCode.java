package com.moduta.simulator.domain;

import com.moduta.common.core.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Simulator API 명세서 6장의 오류 코드. 구현한 API가 쓰는 코드부터 둔다. */
@Getter
@RequiredArgsConstructor
public enum SimulatorErrorCode implements ErrorCode {
    SIM_INVALID_REQUEST(400, "요청 값이 올바르지 않습니다."),
    SIM_KEY_FILE_INVALID(400, "단말 키 파일에 틀린 행이 있어 적재하지 않았습니다."),
    SIM_KEY_DUPLICATED(409, "이미 적재한 단말 키가 있어 적재하지 않았습니다."),
    SIM_STATION_NOT_FOUND(404, "대여소 사본에 없는 대여소입니다."),
    SIM_DEVICE_NOT_LINKED(404, "그 자전거에 연결된 가상 단말이 없습니다."),
    SIM_DEVICE_MOVING(409, "이동 중인 가상 자전거입니다. 멈춘 뒤나 도착한 뒤 다시 해 주세요."),
    SIM_ANOMALY_TARGET_MISMATCH(400, "그 대상에는 쓸 수 없는 이상 재현입니다."),
    SIM_TARGET_NOT_FOUND(404, "없는 가상 단말 또는 가상 비콘입니다."),
    SIM_INTERNAL_AUTH_REQUIRED(401, "내부 인증이 필요합니다."),
    SIM_PAYMENT_MISMATCH(409, "같은 결제 번호의 처음 요청과 내용이 다릅니다."),
    SIM_CANCEL_MISMATCH(409, "같은 환불 번호의 처음 요청과 내용이 다릅니다.");

    private final int status;
    private final String message;
}
