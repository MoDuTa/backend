package com.moduta.billing.domain.pass;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 조회할 때 계산하는 화면 상태(R-BIL-03) */
@Getter
@RequiredArgsConstructor
public enum PassDisplayStatus {
    VALID(0),
    UNUSED(1),
    /** 대여 제한이나 지자체 운영 제한 */
    UNAVAILABLE(2),
    REFUNDING(3),
    /** 발급 전 승계 대기 */
    SUCCESSION_WAITING(4),
    EXPIRED(5),
    REFUNDED(5),
    VOID(5);

    /** 내 이용권 목록에서 보이는 순서(F-BIL-03 3단계). 지난 이용권은 상태를 나누지 않는다. */
    private final int listOrder;
}
