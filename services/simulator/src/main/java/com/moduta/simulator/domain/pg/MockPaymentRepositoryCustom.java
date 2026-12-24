package com.moduta.simulator.domain.pg;

import java.time.OffsetDateTime;

/** 두 pod가 함께 처리해도 거래 하나와 맞는 누계를 남기는 쓰기. 바뀐 행 수를 돌려준다. */
public interface MockPaymentRepositoryCustom {

    /** 같은 결제 번호가 이미 있으면 0. 처음 거래는 바뀌지 않는다. */
    int insertIfAbsent(MockPayment payment);

    /** 이미 보이는 승인이고 남은 금액 안일 때만 취소 누계를 늘린다. 아니면 0. */
    int addCanceledTotalIfCancelable(String paymentId, int cancelAmount, OffsetDateTime now);

    /** 보존 기간이 지난 거절 기록을 지운다. 승인은 언제든 환불이 올 수 있어 지우지 않는다(ERD 6장). */
    int deleteDeclinedBefore(OffsetDateTime limit);
}
