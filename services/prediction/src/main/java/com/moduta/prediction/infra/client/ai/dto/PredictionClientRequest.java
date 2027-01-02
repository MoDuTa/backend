package com.moduta.prediction.infra.client.ai.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * AI 예측 API의 요청 본문(API 명세서 3.3). AI 서버는 모르는 항목이 있거나 필수 키가 빠지면 요청 전체를 거절한다. 값이 없어도 키를 보내는 항목과 키를 빼는 항목을
 * 나눠 적는다.
 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@JsonInclude(JsonInclude.Include.ALWAYS)
public class PredictionClientRequest {
    private final String tenantId;
    private final String requestId;
    private final long policySeq;
    private final OffsetDateTime baseTime;
    private final String bundleVersion;
    private final List<Station> stations;

    /** 트럭 요청에만 있다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final @Nullable String planType;

    /** 트럭 요청에만 있다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final @Nullable List<Center> centers;

    /** 대여소 하나의 입력 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class Station {
        private final String stationId;
        private final String centerId;
        private final boolean operating;
        private final OffsetDateTime snapshotAt;
        private final OffsetDateTime receivedAt;
        private final int capacity;
        private final @Nullable Integer normalInventory;
        private final List<@Nullable Integer> rentals;
        private final List<@Nullable Integer> returns;
    }

    /** 센터 하나의 현황과 지금 계획. '현황 없음'이면 현황 항목을 모두 뺀다. */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Center {
        private final String centerId;
        private final boolean operationsAvailable;
        private final @Nullable OffsetDateTime snapshotAt;
        private final @Nullable OffsetDateTime receivedAt;
        private final @Nullable Long planVersion;
        private final @Nullable Integer activeTruckCount;
        private final @Nullable Integer normalLoad;
        private final @Nullable Integer damagedLoad;
        private final @Nullable Integer freeCapacity;
        private final @Nullable List<Work> stations;
        private final @Nullable Plan currentPlan;
    }

    /** 대여소의 남은 작업 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class Work {
        private final String stationId;
        private final int pendingDeliveryQty;
        private final int pendingPickupQty;
        private final boolean inProgress;
        private final boolean arrivalProtected;
        private final @Nullable OffsetDateTime nextEta;
    }

    /** 지금 유효한 계획 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Plan {
        private final String planId;
        private final OffsetDateTime validFrom;
        private final OffsetDateTime validUntil;
        private final List<Standard> stations;
    }

    /** 대여소의 재고 기준 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Standard {
        private final String stationId;
        private final int minInventory;
        private final int targetInventory;
        private final int maxInventory;
    }
}
