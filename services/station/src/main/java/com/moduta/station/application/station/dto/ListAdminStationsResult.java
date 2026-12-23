package com.moduta.station.application.station.dto;

import java.math.BigDecimal;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 관리 대여소 목록과 다음 쪽 정보. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListAdminStationsResult {
    private final List<Item> items;
    private final @Nullable String nextCursor;
    private final int size;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Item {
        private final String stationId;
        private final String stationName;
        private final BigDecimal latitude;
        private final BigDecimal longitude;
        private final String status;
        private final StationInventoryResult inventory;
    }
}
