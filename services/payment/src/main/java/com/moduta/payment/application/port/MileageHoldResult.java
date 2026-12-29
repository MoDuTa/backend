package com.moduta.payment.application.port;

/** 마일리지 보류 요청의 결과(API 명세서 3.9). {@code HELD}가 아니면 카드 승인으로 가지 않는다. */
public enum MileageHoldResult {
    HELD,
    /** 쓸 수 있는 잔액이 부족하다. */
    INSUFFICIENT,
    /** 결제가 이미 끝났거나 나중 차수가 먼저 반영됐다. */
    OUTDATED,
    /** 답이 없거나 알 수 없는 답이다. 보류됐는지 모른다. */
    UNAVAILABLE
}
