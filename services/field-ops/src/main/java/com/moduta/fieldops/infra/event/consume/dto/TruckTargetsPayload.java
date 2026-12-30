package com.moduta.fieldops.infra.event.consume.dto;

import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** EV-PRD-03 재배치 전체 목표 이벤트 payload. */
public record TruckTargetsPayload(
        @Nullable String tenantId,
        @Nullable String centerId,
        @Nullable String planId,
        @Nullable OffsetDateTime baseAt,
        @Nullable Long policySeq,
        @Nullable String policyId,
        @Nullable String policyModelVersion,
        @Nullable OffsetDateTime validFrom,
        @Nullable OffsetDateTime validUntil,
        @Nullable List<StationTarget> stations) {

    public record StationTarget(
            @Nullable String stationId,
            @Nullable String direction,
            @Nullable Integer truckTargetStock) {}
}
