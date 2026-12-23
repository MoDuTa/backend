package com.moduta.common.tenant;

import java.time.Instant;

/**
 * 아직 적용이 확정되지 않은 예정.
 *
 * @param flags 예정 상태의 판정값 중 서비스가 쓰는 것
 */
public record TenantReservation<F>(long reservationNo, TenantStatus targetStatus, Instant effectiveAt, F flags) {

    /** 적용 시각이 됐는지. 대여와 이용권 구매는 적용 확정을 받기 전에도 이 예정으로 막는다. */
    public boolean isDue(Instant now) {
        return !effectiveAt.isAfter(now);
    }
}
