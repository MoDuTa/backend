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
    RNT_DEVICE_RESPONSE_INVALID(400, "자전거 응답을 확인하지 못했습니다. 다시 시도해 주세요"),
    RNT_DEVICE_SIGNATURE_INVALID(401, "단말 서명이 맞지 않습니다"),
    RNT_ACCESS_DENIED(403, "권한이 없습니다"),
    RNT_TENANT_MISMATCH(403, "이 지역의 자전거·대여가 아닙니다"),
    RNT_NOT_OWNER(403, "본인의 대여 요청이 아닙니다"),
    RNT_BIKE_NOT_FOUND(404, "자전거 번호를 다시 확인해 주세요"),
    RNT_STATION_NOT_FOUND(404, "대여소를 찾을 수 없습니다"),
    RNT_RENTAL_NOT_FOUND(404, "대여를 찾을 수 없습니다"),
    RNT_RIDE_NOT_FOUND(404, "이용 내역을 찾을 수 없습니다"),
    RNT_RENT_REQUEST_NOT_FOUND(404, "대여 요청을 찾을 수 없습니다. QR부터 다시 해 주세요"),
    RNT_UNLOCK_REQUEST_NOT_FOUND(404, "임시잠금 해제 요청을 찾을 수 없습니다"),
    RNT_ANOMALY_NOT_FOUND(404, "이상 건을 찾을 수 없습니다"),
    RNT_REPORT_NOT_FOUND(404, "신고를 찾을 수 없습니다"),
    RNT_SLOT_REQUEST_IN_PROGRESS(409, "결과 확인 중인 대여 요청이 있습니다. 안 풀렸으면 신고해 주세요"),
    RNT_SLOT_RENTAL_IN_PROGRESS(409, "이용 중인 대여가 있습니다. 먼저 반납해 주세요"),
    RNT_SLOT_OCCUPIED_OTHER_TENANT(409, "다른 지역에서 진행 중인 대여가 있습니다"),
    RNT_RETURN_PROCESSING(409, "이전 대여를 정리하고 있습니다. 잠시 후 다시 시도해 주세요"),
    RNT_WITHDRAWAL_IN_PROGRESS(409, "탈퇴 처리 중에는 대여할 수 없습니다"),
    RNT_FEE_PENDING(409, "요금 반영 대기 중입니다. 잠시 후 다시 시도해 주세요"),
    RNT_BIKE_NOT_AVAILABLE(409, "대여할 수 없는 자전거입니다. 다른 자전거를 이용해 주세요"),
    RNT_BIKE_DEVICE_CHECK(409, "단말 확인이 필요한 자전거입니다. 다른 자전거를 이용해 주세요"),
    RNT_BIKE_DEVICE_NOT_LINKED(409, "대여할 수 없는 자전거입니다. 다른 자전거를 이용해 주세요"),
    RNT_TENANT_NOT_RENTABLE(409, "지금은 대여할 수 없는 지역입니다"),
    RNT_POLICY_NOT_READY(409, "운영 정책 확인 중입니다. 잠시 후 다시 시도해 주세요"),
    RNT_UNPAID_EXISTS(409, "미납 요금이 있어 대여가 제한됩니다. 납부 화면으로 이동합니다"),
    RNT_PASS_REQUIRED(409, "이용권이 없거나 만료됐습니다. 구매 화면으로 이동합니다"),
    RNT_PASS_REFUNDING(409, "환불 중인 이용권입니다"),
    RNT_TICKET_EXPIRED(409, "시간이 지났습니다. QR부터 다시 해 주세요"),
    RNT_ATTEMPT_CLOSED(409, "이 요청으로는 더 시도할 수 없습니다. 결과를 확인해 주세요"),
    RNT_NOT_TEMP_LOCKED(409, "임시잠금 상태가 아닙니다. 반납 확인을 눌러 주세요"),
    RNT_RENTAL_ENDED(409, "이미 종료된 대여입니다"),
    RNT_BIKE_TAKEN(409, "다른 이용자가 먼저 대여했습니다. 다른 자전거를 이용해 주세요"),
    RNT_UNAUTHORIZED_OPEN(409, "대여할 수 없는 자전거입니다. 다른 자전거를 이용해 주세요"),
    RNT_REQUEST_ALREADY_DECIDED(409, "이미 결과가 정해진 대여 요청입니다"),
    RNT_SLOT_OCCUPIED_BY_OTHER(409, "이용자가 다른 대여를 하고 있거나 탈퇴해 대여 확정을 할 수 없습니다"),
    RNT_REQUEST_NOT_CONFIRMABLE(409, "열림 기록을 이상 건으로 남긴 대여 요청이라 대여로 확정할 수 없습니다. 실패로 확정해 주세요"),
    RNT_ANOMALY_ALREADY_CLOSED(409, "이미 닫힌 건입니다"),
    RNT_ANOMALY_NOT_CLOSABLE(409, "정해진 절차로만 닫을 수 있는 건입니다"),
    RNT_POLICY_VERSION_INVALID(409, "요금 항목을 확인할 수 없거나 아직 시행 전인 정책 버전입니다"),
    RNT_BIKE_NOT_UNRECOVERED(409, "미회수 자전거가 아닙니다"),
    RNT_TENANT_ENDED(409, "운영 종료한 지자체에서는 할 수 없습니다"),
    RNT_REQUEST_CONFLICT(409, "같은 번호로 다른 내용이 왔습니다"),
    RNT_DEPENDENCY_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요"),
    RNT_TEMPORARILY_UNAVAILABLE(503, "잠시 후 다시 시도해 주세요");

    private final int status;
    private final String message;
}
