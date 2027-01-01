package com.moduta.prediction.api.internal.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PRD-07 계획 최신 상태 조회 응답. 계획이 없으면 센터 번호와 두 상태만 있다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetCenterPlanStateResponse {

    /** 지금 유효한 계획이 있는지 */
    public enum PlanStatus {
        VALID,
        NO_PLAN
    }

    private final String centerId;
    private final PlanStatus planStatus;
    private final @Nullable String refreshStatus;
    private final @Nullable String planId;
    private final @Nullable OffsetDateTime validFrom;
    private final @Nullable OffsetDateTime validUntil;
    private final @Nullable Long lastPolicySeq;
    private final @Nullable OffsetDateTime lastBaseAt;
    private final @Nullable String targetSource;
    private final @Nullable OffsetDateTime targetValidFrom;
    private final @Nullable OffsetDateTime targetValidUntil;
    private final @Nullable List<Station> stations;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Station {
        private final String stationId;
        private final int minStock;
        private final int optimalStock;
        private final int maxStock;

        /** 목표가 보류되거나 빠졌으면 null. '없음'은 NONE이다 */
        private final @Nullable String direction;

        private final @Nullable Integer truckTargetStock;
    }
}
