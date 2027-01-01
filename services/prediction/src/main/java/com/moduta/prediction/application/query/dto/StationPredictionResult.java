package com.moduta.prediction.application.query.dto;

import com.moduta.prediction.domain.forecast.Forecast;
import com.moduta.prediction.domain.relocation.Direction;
import com.moduta.prediction.domain.saturation.SaturationLevel;
import com.moduta.prediction.domain.saturation.UnavailableReason;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 대여소 하나의 재고·예측 현황. 예측 대상 대여소가 아니면 번호만 있다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class StationPredictionResult {
    private final String stationId;
    private final boolean target;
    private final @Nullable SaturationLevel saturationLevel;
    private final @Nullable UnavailableReason unavailableReason;
    private final @Nullable Integer stockCount;
    private final @Nullable OffsetDateTime stockChangedAt;
    private final @Nullable String centerId;

    /** 지금 유효한 계획. 포화도에만 이어 쓰는 직전 재고 기준은 여기에 넣지 않는다 */
    private final @Nullable String planId;

    private final @Nullable Integer minStock;
    private final @Nullable Integer optimalStock;
    private final @Nullable Integer maxStock;
    private final @Nullable OffsetDateTime standardValidFrom;
    private final @Nullable OffsetDateTime standardValidUntil;
    private final @Nullable Direction direction;
    private final @Nullable Integer truckTargetStock;
    private final @Nullable OffsetDateTime targetValidFrom;
    private final @Nullable OffsetDateTime targetValidUntil;
    private final @Nullable MileagePolicyResult mileagePolicy;
    private final @Nullable OffsetDateTime forecastBaseAt;

    /** 예측 대상인데 예측값이 한 번도 없었으면 비어 있다 */
    private final @Nullable List<Forecast> forecasts;

    private final @Nullable String forecastReason;
    private final @Nullable String mileageReason;
    private final @Nullable String truckReason;

    public static StationPredictionResult notTarget(String stationId) {
        return builder().stationId(stationId).target(false).build();
    }
}
