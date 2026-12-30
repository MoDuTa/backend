package com.moduta.payment.domain.migration;

public interface MigratedPaymentRepositoryCustom {

    /** 같은 반영 요청 번호나 같은 원본이 이미 있으면 0. 다른 pod가 저장하는 중이면 끝나기를 기다린다. */
    int insertIfAbsent(MigratedPayment payment);
}
