package com.moduta.rental.regional.domain.bike;

import org.jspecify.annotations.Nullable;

/**
 * 자전거 목록의 조건. null이면 거르지 않는다.
 *
 * @param stationId 현재 대여소
 */
public record BikeFilter(
        @Nullable String bikeNo,
        @Nullable String stationId,
        @Nullable UsageStatus usageStatus,
        @Nullable Boolean isSignalLost) {}
