package com.moduta.fieldops.application.route.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-06·07 배송기사 추천 동선·위치 갱신·건너뛰기·방문 완료 업무 결과. */
public final class RouteResult {
    private RouteResult() {}

    public record Stock(
            @Nullable Integer availableCount,
            @Nullable Integer brokenCount,
            @Nullable OffsetDateTime stockAsOf,
            @Nullable Integer minQty,
            @Nullable Integer targetQty,
            @Nullable Integer maxQty,
            @Nullable Integer targetStock) {}

    public record TaskBike(String bikeNo, @Nullable String reportSummary, String status) {}

    public record Task(
            String taskId,
            String workType,
            int assignedQty,
            int doneQty,
            @Nullable String appliedRule,
            List<TaskBike> bikes) {}

    public record Visit(
            String visitId,
            int visitSeq,
            String placeType,
            @Nullable String stationId,
            @Nullable String centerId,
            @Nullable BigDecimal targetLatitude,
            @Nullable BigDecimal targetLongitude,
            @Nullable OffsetDateTime locationCheckedAt,
            String status,
            String origin,
            @Nullable OffsetDateTime etaAt,
            @Nullable Stock stock,
            List<Task> tasks) {}

    public record Route(
            long planVersion,
            @Nullable OffsetDateTime planConfirmedAt,
            @Nullable OffsetDateTime departureAt,
            boolean isForecastMissing,
            int normalLoad,
            int brokenLoad,
            List<Visit> visits) {}

    public record LocationUpdated(
            OffsetDateTime gpsUpdatedAt, @Nullable Long planVersion) {}

    public record Skipped(String visitId, String status, OffsetDateTime cooldownExpiresAt) {}

    public record Completed(
            String visitId,
            String status,
            OffsetDateTime closedAt,
            int collectedQty,
            int deployedQty,
            boolean isRelocationCounted,
            int normalLoad,
            int brokenLoad) {}
}
