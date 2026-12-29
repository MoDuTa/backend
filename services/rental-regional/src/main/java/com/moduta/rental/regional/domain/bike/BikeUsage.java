package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 자전거의 지금 이용 정보.
 *
 * @param unrecoveredReason 미회수일 때만 있는 회수 사유
 * @param currentStationId 현재 대여소
 * @param stateChangedAt 이용 상태나 현재 대여소를 마지막으로 바꾼 시각
 */
public record BikeUsage(
        String bikeNo,
        UsageStatus status,
        @Nullable String unrecoveredReason,
        @Nullable String currentStationId,
        boolean isLongUnrecovered,
        OffsetDateTime stateChangedAt) {}
