package com.moduta.fieldops.infra.event.consume.dto;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** EV-PRD-02 재배치 전체 계획 이벤트 payload. */
public record RelocationPlanPayload(
        @Nullable String tenantId,
        @Nullable String centerId,
        @Nullable String planId,
        @Nullable OffsetDateTime baseAt,
        @Nullable Long policySeq,
        @Nullable String policyId,
        @Nullable String policyModelVersion,
        @Nullable OffsetDateTime validFrom,
        @Nullable OffsetDateTime validUntil,
        @Nullable OffsetDateTime initialTargetUntil,
        @Nullable List<StationPlan> stations) {

    public record StationPlan(
            @Nullable String stationId,
            @Nullable String applyType,
            @Nullable Integer minStock,
            @Nullable Integer optimalStock,
            @Nullable Integer maxStock,
            @Nullable String direction,
            @Nullable Integer truckTargetStock,
            @Nullable Integer recommendedQty) {}
}
