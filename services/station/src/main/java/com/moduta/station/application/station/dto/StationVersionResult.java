package com.moduta.station.application.station.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STN-11 사본 대조용 조회. API-STN-15의 폐쇄 포함 대여소별 최신 버전. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class StationVersionResult {
    private final String stationId;
    private final long stationVersion;
}
