package com.moduta.simulator.application.pg.dto;

import com.moduta.simulator.domain.pg.MockCard;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-12 결제 승인·취소 응답. 승인 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApprovePaymentCommand {
    private final String paymentId;
    private final int amount;
    private final MockCard mockCard;
}
