package com.moduta.prediction.infra.client.ai.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** AI 예측 API의 응답 본문(API 명세서 3.3). 세 API의 틀이 같아 하나로 읽고, 부른 API의 결과만 쓴다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PredictionClientResponse {
    private @Nullable String tenantId;
    private @Nullable String requestId;
    private @Nullable Long policySeq;
    private @Nullable OffsetDateTime baseTime;
    private @Nullable OffsetDateTime cutoff;
    private @Nullable String bundleVersion;
    private @Nullable String planType;
    private @Nullable List<@Nullable Station> stations;

    /** 대여소 하나의 결과 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Station {
        private @Nullable String stationId;
        private @Nullable String centerId;
        private @Nullable Result<Map<String, @Nullable Horizon>> forecast;
        private @Nullable Result<Mileage> mileage;
        private @Nullable Result<Truck> truck;
        private @Nullable TruckPlan truckPlan;
    }

    /** API마다 같은 결과의 틀 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Result<V> {
        private @Nullable Boolean available;
        private @Nullable String reason;
        private @Nullable String policy;
        private @Nullable String version;
        private @Nullable OffsetDateTime validFrom;
        private @Nullable OffsetDateTime validUntil;
        private @Nullable V value;
    }

    /** 한 구간의 예측값 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Horizon {
        private @Nullable BigDecimal rental;

        @JsonProperty("return")
        private @Nullable BigDecimal giveback;

        private @Nullable BigDecimal inventory;
    }

    /** 제안 금액 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Mileage {
        private @Nullable Integer rentalMileage;
        private @Nullable Integer returnMileage;
    }

    /** 트럭 목표. 재고 기준은 {@link TruckPlan}에서 받는다. */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Truck {
        private @Nullable String planId;
        private @Nullable Integer interventionPercent;
        private @Nullable String truckAction;
        private @Nullable Integer truckTargetInventory;
    }

    /** 전체 계획 응답의 재고 기준 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class TruckPlan {
        private @Nullable String planId;
        private @Nullable OffsetDateTime planFrom;
        private @Nullable OffsetDateTime planUntil;
        private @Nullable Integer minInventory;
        private @Nullable Integer targetInventory;
        private @Nullable Integer maxInventory;
    }
}
