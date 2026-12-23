package com.moduta.station.application.map.dto;

import com.moduta.station.application.station.dto.StationInventoryResult;
import java.math.BigDecimal;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STN-01 시민 지도에서 대여소 찾기. 지점 목록 또는 화면 전체의 묶음, 지역 공통 안내. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListPublicStationsResult {
    public static final int POINT_LIMIT = 500;
    public static final int CLUSTER_LIMIT = 400;

    private final String tenantGuide;
    private final boolean hasReturnStation;
    private final boolean hasMore;

    @Builder.Default
    private final List<Point> points = List.of();

    @Builder.Default
    private final List<Cluster> clusters = List.of();

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Point {
        private final String stationId;
        private final String stationName;
        private final String tenantId;
        private final @Nullable String tenantName;
        private final String tenantGuide;
        private final boolean returnAllowed;
        private final BigDecimal latitude;
        private final BigDecimal longitude;
        private final String status;
        private final StationInventoryResult inventory;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Cluster {
        private final BigDecimal latitude;
        private final BigDecimal longitude;
        private final int stationCount;
    }
}
