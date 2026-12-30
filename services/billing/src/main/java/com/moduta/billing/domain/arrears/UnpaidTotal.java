package com.moduta.billing.domain.arrears;

/** 미납 상태인 건의 합계(원)와 건수 */
public record UnpaidTotal(long amount, long count) {}
