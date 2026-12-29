package com.moduta.payment.infra.client.simulator.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-17 부분·전체 취소 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CancelPaymentClientRequest {
    private final String refundId;
    private final String paymentId;
    private final int cancelAmount;
}
