package com.moduta.billing.domain.charge;

/** 같은 대여의 확정 차수를 구별한다. */
public record ChargeRevisionId(String rentalId, long revision) {}
