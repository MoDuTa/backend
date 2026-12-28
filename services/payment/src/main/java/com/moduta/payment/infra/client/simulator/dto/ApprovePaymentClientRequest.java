package com.moduta.payment.infra.client.simulator.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-16 승인 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApprovePaymentClientRequest {
    private final String paymentId;
    private final int amount;
    private final String mockCard;
}
