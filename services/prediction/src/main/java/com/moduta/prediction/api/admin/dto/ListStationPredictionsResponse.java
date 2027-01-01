package com.moduta.prediction.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PRD-02~04 관리자 재고·예측 현황 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListStationPredictionsResponse {
    private final @Nullable OffsetDateTime baseAt;
    private final List<RefreshState> refreshStates;
    private final List<Station> stations;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class RefreshState {
        private final String apiType;
        private final @Nullable String refreshStatus;
        private final @Nullable OffsetDateTime lastSuccessBaseAt;
        private final @Nullable OffsetDateTime statusChangedAt;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Station {
        private final String stationId;

        @JsonProperty("isTarget")
        private final boolean target;

        private final @Nullable String saturationLevel;
        private final @Nullable String unavailableReason;
        private final @Nullable Integer stockCount;
        private final @Nullable OffsetDateTime stockChangedAt;
        private final @Nullable String centerId;
        private final @Nullable String planId;
        private final @Nullable Integer minStock;
        private final @Nullable Integer optimalStock;
        private final @Nullable Integer maxStock;
        private final @Nullable OffsetDateTime standardValidFrom;
        private final @Nullable OffsetDateTime standardValidUntil;
        private final @Nullable String direction;
        private final @Nullable Integer truckTargetStock;
        private final @Nullable OffsetDateTime targetValidFrom;
        private final @Nullable OffsetDateTime targetValidUntil;
        private final @Nullable MileagePolicy mileagePolicy;
        private final @Nullable OffsetDateTime forecastBaseAt;
        private final @Nullable List<Forecast> forecasts;
        private final @Nullable String forecastReason;
        private final @Nullable String mileageReason;
        private final @Nullable String truckReason;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class MileagePolicy {

        @JsonProperty("isHeld")
        private final boolean held;

        @JsonProperty("isRentPaid")
        private final @Nullable Boolean rentPaid;

        private final @Nullable Integer rentAmount;

        @JsonProperty("isReturnPaid")
        private final @Nullable Boolean returnPaid;

        private final @Nullable Integer returnAmount;
        private final OffsetDateTime validFrom;
        private final OffsetDateTime validUntil;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Forecast {
        private final int horizonMin;
        private final BigDecimal expectedRent;
        private final BigDecimal expectedReturn;
        private final BigDecimal expectedStock;
    }
}
