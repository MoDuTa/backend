package com.moduta.simulator.application.pg;

import com.moduta.simulator.application.pg.dto.ApprovePaymentCommand;
import com.moduta.simulator.application.pg.dto.CancelPaymentCommand;
import com.moduta.simulator.domain.pg.MockCard;

final class PgCommands {

    private PgCommands() {}

    static ApprovePaymentCommand approve(String paymentId, int amount, MockCard card) {
        return ApprovePaymentCommand.builder()
                .paymentId(paymentId)
                .amount(amount)
                .mockCard(card)
                .build();
    }

    static CancelPaymentCommand cancel(String refundId, String paymentId, int cancelAmount) {
        return CancelPaymentCommand.builder()
                .refundId(refundId)
                .paymentId(paymentId)
                .cancelAmount(cancelAmount)
                .build();
    }
}
