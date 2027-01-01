package com.moduta.prediction.api.publicapi.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PRD-01 지도용 포화도 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetSaturationLevelsResponse {
    private final @Nullable OffsetDateTime baseAt;
    private final List<Station> stations;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Station {
        private final String stationId;

        /** 예측 대상 대여소가 아니면 null. 예측 불가는 UNAVAILABLE이다 */
        private final @Nullable String saturationLevel;
    }
}
