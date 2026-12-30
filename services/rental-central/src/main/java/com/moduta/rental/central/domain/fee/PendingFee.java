package com.moduta.rental.central.domain.fee;

/** 새 대여를 막는 반영 대기 요금 */
public record PendingFee(String tenantId, String rentalId) {}
