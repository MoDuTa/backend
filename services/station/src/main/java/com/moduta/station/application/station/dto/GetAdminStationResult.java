package com.moduta.station.application.station.dto;

import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 관리 대여소 상세. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetAdminStationResult {
    private final String stationId;
    private final String stationName;
    private final String status;
    private final StationInventoryResult inventory;
    private final BigDecimal latitude;
    private final BigDecimal longitude;
    private final String address;
    private final int rackCount;
    private final @Nullable String operatingHours;
    private final @Nullable String closedDays;
    private final String districtCode;
    private final String adminDongCode;
    private final long stationVersion;
}
