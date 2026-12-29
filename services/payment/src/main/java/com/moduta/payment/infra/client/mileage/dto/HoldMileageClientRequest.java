package com.moduta.payment.infra.client.mileage.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-MIL-11 결제 마일리지 보류 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class HoldMileageClientRequest {
    private final String paymentId;
    private final long requestSeq;
    private final String userId;
    private final String tenantId;
    private final int amount;
}
