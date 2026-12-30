package com.moduta.billing.domain.arrears;

/** 한 회원의 지자체별 미납 합계(원)와 건수 */
public record TenantUnpaidTotal(String tenantId, long amount, long count) {}
