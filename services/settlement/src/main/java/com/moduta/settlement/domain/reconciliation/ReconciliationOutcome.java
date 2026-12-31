package com.moduta.settlement.domain.reconciliation;

/** 한 지자체·달을 payment와 비교한 결과(ERD 3.7) */
public enum ReconciliationOutcome {
    CLOSED,
    HOLD,
    /** 비교한 뒤 새 반영이 들어와 확정하지 않고 다음 날로 넘김 */
    DEFERRED
}
