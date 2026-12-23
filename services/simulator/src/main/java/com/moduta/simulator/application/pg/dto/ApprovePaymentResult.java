package com.moduta.simulator.application.pg.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-12 결제 승인·취소 응답. 승인 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApprovePaymentResult {
    private final String paymentId;
    private final String result;
    private final int amount;
    private final OffsetDateTime requestedAt;
}
