package com.moduta.rental.regional.api.internal.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-39 현장 현황 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetFieldStatusResponse {
    private final OffsetDateTime baseAt;
    private final List<Station> stations;
    private final List<StationTarget> stationTargets;
    private final List<OutsideTarget> outsideTargets;

    /** 대여소의 대여 가능 자전거 수 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Station {
        private final String stationId;
        private final int availableCount;
    }

    /** 대여소에 있는 회수 대상 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class StationTarget {
        private final String bikeNo;
        private final String stationId;
        private final String reason;
    }

    /** 대여소 밖 회수 대상 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class OutsideTarget {
        private final String bikeNo;
        private final String reason;
        private final double latitude;
        private final double longitude;
        private final OffsetDateTime locatedAt;
    }
}
