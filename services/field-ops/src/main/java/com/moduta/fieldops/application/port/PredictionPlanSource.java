package com.moduta.fieldops.application.port;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-FOP-09 prediction 계획 최신 상태 조회(API-PRD-07) 포트(D-FOP-31). */
public interface PredictionPlanSource {
    Optional<CenterPlanState> readPlanState(String centerId);

    record CenterPlanState(
            String centerId,
            String planId,
            long lastPolicySeq,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            @Nullable OffsetDateTime targetValidFrom,
            @Nullable OffsetDateTime targetValidUntil,
            List<StationPlanState> stations) {
        public CenterPlanState {
            stations = List.copyOf(stations);
        }
    }

    record StationPlanState(
            String stationId,
            int minStock,
            int optimalStock,
            int maxStock,
            @Nullable String direction,
            @Nullable Integer truckTargetStock) {}
}
