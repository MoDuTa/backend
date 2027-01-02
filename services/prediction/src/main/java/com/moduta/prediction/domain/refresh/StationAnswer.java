package com.moduta.prediction.domain.refresh;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * AI가 답한 대여소 하나의 결과(API 명세서 3.3). 형식만 확인했고 값은 아직 확인하지 않았다.
 *
 * @param isAvailable 거짓이면 보류다. 사유가 아니라 이 값으로 가른다
 * @param plan 전체 계획 응답의 재고 기준. 그 밖의 응답이거나 기준이 없으면 null
 */
public record StationAnswer<V>(
        String stationId,
        boolean isAvailable,
        @Nullable String reason,
        @Nullable String policy,
        @Nullable String version,
        @Nullable V value,
        @Nullable PlanAnswer plan) {

    /** 빈 글자는 오지 않은 것과 같다. */
    public StationAnswer {
        policy = policy == null || policy.isBlank() ? null : policy;
        version = version == null || version.isBlank() ? null : version;
    }

    /** 구간(분)마다의 예측값 */
    public record ForecastValue(Map<Integer, HorizonValue> horizons) {}

    /** 한 구간의 예측 대여량·반납량·재고 */
    public record HorizonValue(
            @Nullable BigDecimal rental,
            @Nullable BigDecimal giveback,
            @Nullable BigDecimal inventory) {}

    /** 제안 금액(P) */
    public record MileageValue(
            @Nullable Integer rentAmount, @Nullable Integer returnAmount) {}

    /** 트럭 목표와 그 목표가 속한 계획 */
    public record TruckValue(
            @Nullable String planId,
            @Nullable String truckAction,
            @Nullable Integer truckTargetStock,
            @Nullable Integer interventionPercent) {}

    /** 대여소마다 온 재고 기준과 센터 계획의 번호·적용 구간 */
    public record PlanAnswer(
            @Nullable String planId,
            @Nullable OffsetDateTime validFrom,
            @Nullable OffsetDateTime validUntil,
            @Nullable Integer minStock,
            @Nullable Integer optimalStock,
            @Nullable Integer maxStock) {}
}
