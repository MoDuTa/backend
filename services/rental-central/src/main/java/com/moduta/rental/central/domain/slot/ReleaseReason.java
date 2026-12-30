package com.moduta.rental.central.domain.slot;

/** 자리를 해제한 이유(EV-RNT-11) */
public enum ReleaseReason {
    /** 대여 종료 */
    RENTAL_ENDED,
    /** 대여 요청 실패 확정 */
    REQUEST_FAILED,
    /** 잠금 해제 실패 신고. 자리를 다시 잡으려다 확정하지 못했을 때도 같다 */
    REPORT_RELEASED
}
