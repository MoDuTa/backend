package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 끝난 대여의 종료 사유, 시각, 반납 대여소. 정정하면 바뀐 값이다.
 *
 * @param returnStationId 반납 계열로 끝나지 않았으면 null
 * @param isLateReturn 유예시간을 넘겨 끝났는지
 * @param isNoCharge 요금 없이 종료했는지(F-RNT-07 A2). 확정 요금은 0원이고 통계의 대여 건수에서 빠진다
 */
public record RideEnd(
        EndReason reason,
        OffsetDateTime endedAt,
        @Nullable String returnStationId,
        boolean isLateReturn,
        boolean isNoCharge) {

    public static RideEnd of(
            Rental rental, EndReason reason, OffsetDateTime endedAt, @Nullable String returnStationId) {
        return new RideEnd(reason, endedAt, returnStationId, rental.isLateAt(endedAt), rental.isNoCharge());
    }

    /** 대여가 확정됐지만 풀리지 않아 타지 못한 대여를 요금 없이 끝낸다. */
    public static RideEnd ofNoCharge(Rental rental, OffsetDateTime endedAt) {
        return new RideEnd(EndReason.ADMIN_CLOSED, endedAt, null, rental.isLateAt(endedAt), true);
    }
}
