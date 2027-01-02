package com.moduta.payment.domain.migration;

/** 기존 서비스 결제의 저장 결과. */
public enum MigratedPaymentOutcome {
    SAVED,
    /** 같은 원본을 다른 반영 요청 번호로 이미 저장했다. */
    LINKED,
    REJECTED,
    /** 저장한 것이 없다. 저장 결과 조회에서만 쓴다. */
    NONE
}
