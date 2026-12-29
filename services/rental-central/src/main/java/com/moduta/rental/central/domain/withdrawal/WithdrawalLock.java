package com.moduta.rental.central.domain.withdrawal;

import java.time.OffsetDateTime;

/**
 * 탈퇴 요청 하나의 잠금 기록.
 *
 * @param recordedAt 행을 넣은 시각. 잠금으로 넣었으면 잠근 시각이다
 */
public record WithdrawalLock(Status status, OffsetDateTime recordedAt) {

    /** 잠금 상태 */
    public enum Status {
        /** 잠금 */
        LOCKED,
        /** 해제 */
        RELEASED,
        /** 탈퇴 확정 */
        CONFIRMED
    }
}
