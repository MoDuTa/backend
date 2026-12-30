package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 끝난 대여의 종료 사유, 시각, 반납 대여소. 정정하면 바뀐 값이다.
 *
 * @param returnStationId 반납 계열로 끝나지 않았으면 null
 * @param isLateReturn 유예시간을 넘겨 끝났는지
 */
public record RideEnd(
        EndReason reason, OffsetDateTime endedAt, @Nullable String returnStationId, boolean isLateReturn) {

    public static RideEnd of(
            Rental rental, EndReason reason, OffsetDateTime endedAt, @Nullable String returnStationId) {
        return new RideEnd(reason, endedAt, returnStationId, rental.isLateAt(endedAt));
    }
}
