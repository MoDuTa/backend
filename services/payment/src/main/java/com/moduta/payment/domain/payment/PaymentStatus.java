package com.moduta.payment.domain.payment;

/** 결제 상태(R-PAY-03). */
public enum PaymentStatus {
    PENDING,
    APPROVING,
    SUCCEEDED,
    FAILED,
    CANCELED,
    EXPIRED;

    /** 결제 종료인지. 종료된 결제는 상태가 바뀌지 않는다. */
    public boolean isClosed() {
        return this != PENDING && this != APPROVING;
    }
}
