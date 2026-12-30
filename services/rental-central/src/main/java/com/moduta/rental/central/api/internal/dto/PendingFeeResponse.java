package com.moduta.rental.central.api.internal.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 새 대여를 막는 반영 대기 요금 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PendingFeeResponse {
    private final String tenantId;
    private final String rentalId;
}
