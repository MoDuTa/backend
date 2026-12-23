package com.moduta.simulator.application.pg.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-12 결제 승인·취소 응답. 부분·전체 취소 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CancelPaymentCommand {
    private final String refundId;
    private final String paymentId;
    private final int cancelAmount;
}
