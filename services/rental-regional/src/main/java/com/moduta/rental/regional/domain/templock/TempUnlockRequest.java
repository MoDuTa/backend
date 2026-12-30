package com.moduta.rental.regional.domain.templock;

import java.time.OffsetDateTime;

/**
 * 예비 경로의 임시잠금 해제 요청(ERD 3.8).
 *
 * @param attemptDeadlineAt 시도 마감. 허가값을 다시 받아도 바뀌지 않는다
 */
public record TempUnlockRequest(
        String unlockRequestId, String rentalId, TempUnlockStatus status, OffsetDateTime attemptDeadlineAt) {

    /** 결과가 정해지지 않아 더 승인할 수 있는지. 시도 마감은 따로 본다 */
    public boolean isOpen() {
        return status == TempUnlockStatus.ISSUED || status == TempUnlockStatus.PENDING_UNLOCK;
    }
}
