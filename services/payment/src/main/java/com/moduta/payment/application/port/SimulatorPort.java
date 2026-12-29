package com.moduta.payment.application.port;

import com.moduta.payment.domain.payment.MockCard;

/** 결제 시뮬레이터(simulator). */
public interface SimulatorPort {

    /** 카드 승인을 요청한다(API-SIM-16). 결제마다 한 번만 부른다. */
    CardApprovalResult requestApproval(String paymentId, int cardAmount, MockCard mockCard);

    /** 결제의 승인 거래를 조회한다(API-SIM-18). */
    ApprovalLookupResult findApproval(String paymentId);

    /**
     * 카드 취소를 요청한다(API-SIM-17). 같은 번호로 다시 요청해도 한 번만 취소된다.
     *
     * @param cancelId 환불 번호나 이상 취소의 취소 번호
     */
    CardCancelResult requestCancel(String cancelId, String paymentId, int cancelAmount);

    /** 취소 기록을 조회한다(API-SIM-19). */
    CardCancelResult findCancel(String cancelId);
}
