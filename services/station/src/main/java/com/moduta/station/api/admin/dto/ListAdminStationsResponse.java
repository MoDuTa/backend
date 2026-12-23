package com.moduta.station.api.admin.dto;

import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 관리 대여소 목록의 한 지점. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListAdminStationsResponse {
    private final String stationId;
    private final String stationName;
    private final BigDecimal latitude;
    private final BigDecimal longitude;
    private final String status;
    private final StationInventoryResponse inventory;
}
