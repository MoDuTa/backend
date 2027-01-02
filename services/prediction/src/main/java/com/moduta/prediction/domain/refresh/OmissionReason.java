package com.moduta.prediction.domain.refresh;

import lombok.RequiredArgsConstructor;

/** prediction이 대여소나 센터를 빼거나 버린 사유(ERD 3.10). AI의 보류는 여기에 넣지 않는다. */
@RequiredArgsConstructor
public enum OmissionReason {
    NO_CENTER(false),
    NO_OPS(true),
    STALE_OPS(true),
    DUPLICATE(false),
    NOT_IN_RESPONSE(false),
    BAD_VALUE(false),
    BAD_STANDARD(false),
    BAD_TARGET(false),
    NO_STANDARD(true),
    BAD_PLAN(true),
    PLAN_MISMATCH(true);

    private final boolean isCenterReason;

    boolean isCenterReason() {
        return isCenterReason;
    }
}
