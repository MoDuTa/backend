package com.moduta.payment.domain.payment;

public interface PaymentRepositoryCustom {

    /** 같은 원 업무의 결제가 이미 있으면 0. 다른 pod가 저장하는 중이면 끝나기를 기다린다. */
    int insertIfAbsent(Payment payment);
}
