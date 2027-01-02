package com.moduta.payment.domain.migration;

/** 기존 서비스 결제를 최종 거절한 까닭. */
public enum MigratedPaymentRejectReason {
    /** 처음 온 결제인데 보관 기간이 지났다(D-PAY-28). */
    RETENTION_EXPIRED,
    /** 같은 결제를 다른 회원 번호로 이미 저장했다. 탈퇴한 뒤 다시 가입한 회원이면 생긴다(D-PAY-27). */
    USER_MISMATCH
}
