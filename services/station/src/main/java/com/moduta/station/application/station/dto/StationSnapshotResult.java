package com.moduta.station.application.station.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STN-11 사본 대조용 조회. API-STN-16·17의 대여소 한 곳과 현재 설치된 비콘 목록. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class StationSnapshotResult {
    private final String tenantId;
    private final String stationId;
    private final long stationVersion;
    private final String stationName;
    private final OffsetDateTime changedAt;
    private final String districtCode;
    private final String adminDongCode;
    private final BigDecimal latitude;
    private final BigDecimal longitude;
    private final int rackCount;
    private final String status;
    private final List<String> beaconIds;
}
