package com.moduta.fieldops.application.plan.dto;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-09 10분 재배치 전체 목표(EV-PRD-03) 수신 입력. */
public record TruckTargetsCommand(
        String tenantId,
        String centerId,
        String planId,
        OffsetDateTime baseAt,
        long policySeq,
        String policyId,
        @Nullable String policyModelVersion,
        OffsetDateTime validFrom,
        OffsetDateTime validUntil,
        List<StationItem> stations) {

    public record StationItem(
            @Nullable String stationId,
            @Nullable String direction,
            @Nullable Integer truckTargetStock) {}
}
