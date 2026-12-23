package com.moduta.station.api.open.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.moduta.station.api.admin.dto.StationInventoryResponse;
import java.math.BigDecimal;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STN-01 시민 지도에서 대여소 찾기. 지도에는 mode, 이름 검색에는 hasMore를 보낸다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PublicStationListResponse {
    private final List<? extends Item> data;
    private final Page page;

    public sealed interface Item permits Point, Cluster {}

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Point implements Item {
        private final String stationId;
        private final String stationName;
        private final String tenantId;
        private final @Nullable String tenantName;
        private final String tenantGuide;
        private final boolean returnAllowed;
        private final BigDecimal latitude;
        private final BigDecimal longitude;
        private final String status;
        private final StationInventoryResponse inventory;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Cluster implements Item {
        private final BigDecimal latitude;
        private final BigDecimal longitude;
        private final int stationCount;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Page {
        private final @Nullable String nextCursor;
        private final int size;
        private final String tenantGuide;
        private final boolean hasReturnStation;

        @JsonInclude(JsonInclude.Include.NON_NULL)
        private final @Nullable String mode;

        @JsonInclude(JsonInclude.Include.NON_NULL)
        private final @Nullable Boolean hasMore;
    }
}
