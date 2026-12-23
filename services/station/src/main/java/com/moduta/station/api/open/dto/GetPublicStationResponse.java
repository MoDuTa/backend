package com.moduta.station.api.open.dto;

import com.moduta.station.api.admin.dto.StationInventoryResponse;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STN-01 시민 지도에서 대여소 찾기. 공개 상세는 시민과 기사에게 같은 현재 위치를 제공한다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetPublicStationResponse {
    private final String stationId;
    private final String stationName;
    private final String tenantId;
    private final @Nullable String tenantName;
    private final String tenantGuide;
    private final boolean hasReturnStation;
    private final boolean returnAllowed;
    private final BigDecimal latitude;
    private final BigDecimal longitude;
    private final String status;
    private final StationInventoryResponse inventory;
    private final String address;
    private final int rackCount;
    private final @Nullable String operatingHours;
    private final @Nullable String closedDays;
}
