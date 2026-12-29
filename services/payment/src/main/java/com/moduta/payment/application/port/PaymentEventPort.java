package com.moduta.payment.application.port;

import com.moduta.payment.application.payment.dto.PaymentResult;

/** 결제 이벤트. 상태를 바꾼 트랜잭션에서 아웃박스에 넣는다. */
public interface PaymentEventPort {

    /** EV-PAY-01 결제 종료. 결제 하나에 한 번만 보낸다. */
    void publishClosed(PaymentResult payment);
}
