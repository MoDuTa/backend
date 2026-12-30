package com.moduta.payment.domain.migration;

/** 기존 서비스 결제를 최종 거절한 까닭. */
public enum MigratedPaymentRejectReason {
    /** 처음 온 결제인데 보관 기간이 지났다(D-PAY-28). */
    RETENTION_EXPIRED
}
