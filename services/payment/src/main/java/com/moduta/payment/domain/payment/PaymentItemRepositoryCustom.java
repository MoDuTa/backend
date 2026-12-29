package com.moduta.payment.domain.payment;

import java.util.List;

public interface PaymentItemRepositoryCustom {

    /** 결제를 새로 저장한 트랜잭션에서 그 항목을 모두 넣는다. */
    void insertAll(List<PaymentItem> items);

    /**
     * 환불할 금액만큼 누계를 올려 예약한다(ERD 3.2).
     *
     * @param item 잔액을 계산할 때 읽은 항목. 그사이 다른 환불이 누계를 바꿨으면 0을 돌려주고 바꾸지 않는다
     */
    int reserveRefund(PaymentItem item, int cardCancelAmount, int mileageRestoreAmount);

    /** 실패한 환불이 예약한 금액을 돌려놓는다. */
    void releaseRefund(String paymentItemId, String tenantId, int cardCancelAmount, int mileageRestoreAmount);
}
