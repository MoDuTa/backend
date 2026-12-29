package com.moduta.billing.domain.pass;

/** 환불액을 정하는 기준(R-BIL-04) */
public enum RefundRule {
    /** 미사용이고 신청 기한 안이라 전액 */
    FULL,
    /** 남은 일수 비례 */
    PRORATED
}
