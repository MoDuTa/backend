package com.moduta.payment.domain.payment;

import java.util.List;

public interface PaymentItemRepositoryCustom {

    /** 결제를 새로 저장한 트랜잭션에서 그 항목을 모두 넣는다. */
    void insertAll(List<PaymentItem> items);
}
