package com.moduta.rental.regional.domain.templock;

/** 임시잠금 해제 요청의 상태(기능명세서 0.3) */
public enum TempUnlockStatus {
    /** 시도권만 발급 */
    ISSUED,
    /** 해제 대기 */
    PENDING_UNLOCK,
    /** 해제됨 */
    UNLOCKED,
    /** 실패 */
    FAILED,
    /** 무효. 같은 대여로 시도권을 다시 받음 */
    VOID
}
