package com.moduta.rental.regional.domain.bike;

import com.moduta.rental.regional.domain.device.EventRef;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 자전거의 지금 이용 정보.
 *
 * @param unrecoveredReason 미회수일 때만 있는 회수 사유
 * @param lostCause 분실일 때만 있는 분실 원인
 * @param preLostStationId 대기 중에 미회수가 됐으면 그때 있던 대여소
 * @param currentStationId 현재 대여소
 * @param rentRequestId 대여 처리 중일 때만 있는 대여 요청 번호
 * @param rentalId 대여 중이거나 임시잠금일 때만 있는 대여 번호
 * @param stateChangedAt 이용 상태나 현재 대여소를 마지막으로 바꾼 시각
 * @param stateEvent 이용 상태를 대여 중 ↔ 임시잠금으로 마지막으로 바꾼 단말 사건(이용 상태 반영 순번)
 */
public record BikeUsage(
        String bikeNo,
        UsageStatus status,
        @Nullable String unrecoveredReason,
        @Nullable String lostCause,
        @Nullable String preLostStationId,
        @Nullable String currentStationId,
        @Nullable String rentRequestId,
        @Nullable String rentalId,
        boolean isLongUnrecovered,
        OffsetDateTime stateChangedAt,
        @Nullable EventRef stateEvent) {

    /** 그 대여소에 있다가 신호가 끊겨 자동 분실된 자전거인지 */
    public boolean isAutoLostAt(String stationId) {
        return "AUTO".equals(lostCause) && stationId.equals(preLostStationId);
    }
}
