package com.moduta.fieldops.application.plan.dto;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-09 2시간 재배치 전체 계획(EV-PRD-02) 수신 입력. */
public record RelocationPlanCommand(
        String tenantId,
        String centerId,
        String planId,
        OffsetDateTime baseAt,
        long policySeq,
        String policyId,
        @Nullable String policyModelVersion,
        OffsetDateTime validFrom,
        OffsetDateTime validUntil,
        @Nullable OffsetDateTime initialTargetUntil,
        List<StationItem> stations) {

    public record StationItem(
            @Nullable String stationId,
            @Nullable String applyType,
            @Nullable Integer minStock,
            @Nullable Integer optimalStock,
            @Nullable Integer maxStock,
            @Nullable String direction,
            @Nullable Integer truckTargetStock,
            @Nullable Integer recommendedQty) {}
}
