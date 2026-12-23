package com.moduta.station.application.map.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STN-01 시민 지도에서 대여소 찾기. 공개 지점의 상세 정보. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetPublicStationResult {
    private final ListPublicStationsResult.Point point;
    private final boolean hasReturnStation;
    private final String address;
    private final int rackCount;
    private final @Nullable String operatingHours;
    private final @Nullable String closedDays;
}
