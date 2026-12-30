package com.moduta.payment.domain.migration;

/** 기존 자료의 시각이 어디까지 있는지(D-PAY-29). */
public enum TimePrecision {
    SECOND,
    /** 날짜까지만 있다. 시각은 그날 한국 시간 0시로 둔다. */
    DATE
}
