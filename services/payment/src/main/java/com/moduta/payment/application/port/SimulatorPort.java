package com.moduta.payment.application.port;

import com.moduta.payment.domain.payment.MockCard;

/** 결제 시뮬레이터(simulator). */
public interface SimulatorPort {

    /** 카드 승인을 요청한다(API-SIM-16). 결제마다 한 번만 부른다. */
    CardApprovalResult requestApproval(String paymentId, int cardAmount, MockCard mockCard);
}
