package com.moduta.fieldops.api.driver.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/** F-FOP-05·06·07·08 배송기사 응답 DTO. */
public final class DriverResponse {
    private DriverResponse() {}

    @Builder
    public record Session(
            String sessionId,
            String status,
            OffsetDateTime startedAt,
            @Nullable OffsetDateTime scheduledDepartureAt) {}

    @Builder
    public record Center(String centerId, String centerName, BigDecimal latitude, BigDecimal longitude) {}

    @Builder
    public record Today(int collectedQty, int deployedQty, int recoveredCount, int centerIntakeCount) {}

    @Builder
    public record NextVisit(
            String visitId,
            String placeType,
            @Nullable String stationId,
            @Nullable OffsetDateTime etaAt) {}

    @Builder
    public record Home(
            String driverId,
            String lockStatus,
            @Nullable Session session,
            @Nullable Center center,
            int normalLoad,
            int brokenLoad,
            int extraCapacity,
            int pendingScanCount,
            Today today,
            @Nullable NextVisit nextVisit,
            List<String> departureTimes,
            @Nullable OffsetDateTime nextDepartureAt,
            @Nullable OffsetDateTime closureScheduledAt) {}

    @Builder
    public record Started(
            String sessionId,
            String status,
            String centerId,
            OffsetDateTime startedAt,
            @Nullable OffsetDateTime scheduledDepartureAt,
            int normalLoad,
            int brokenLoad,
            boolean isRestored) {}

    @Builder
    public record Ended(
            String sessionId,
            String status,
            OffsetDateTime endedAt,
            String endReason,
            int releasedVisitCount,
            int normalLoad,
            int brokenLoad) {}

    @Builder
    public record VisitStock(
            @Nullable Integer availableCount,
            @Nullable Integer brokenCount,
            @Nullable OffsetDateTime stockAsOf,
            @Nullable Integer minQty,
            @Nullable Integer targetQty,
            @Nullable Integer maxQty,
            @Nullable Integer targetStock) {}

    @Builder
    public record TaskBike(String bikeNo, @Nullable String reportSummary, String status) {}

    @Builder
    public record VisitTask(
            String taskId,
            String workType,
            int assignedQty,
            int doneQty,
            @Nullable String appliedRule,
            List<TaskBike> bikes) {}

    @Builder
    public record RouteVisit(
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
            @Nullable VisitStock stock,
            List<VisitTask> tasks) {}

    @Builder
    public record Route(
            long planVersion,
            @Nullable OffsetDateTime planConfirmedAt,
            @Nullable OffsetDateTime departureAt,
            boolean isForecastMissing,
            int normalLoad,
            int brokenLoad,
            List<RouteVisit> visits) {}

    @Builder
    public record LocationUpdated(
            OffsetDateTime gpsUpdatedAt, @Nullable Long planVersion) {}

    @Builder
    public record Skipped(String visitId, String status, OffsetDateTime cooldownExpiresAt) {}

    @Builder
    public record Completed(
            String visitId,
            String status,
            OffsetDateTime closedAt,
            int collectedQty,
            int deployedQty,
            boolean isRelocationCounted,
            int normalLoad,
            int brokenLoad) {}

    @Builder
    public record Scan(
            String scanId,
            String scanType,
            String bikeNo,
            String status,
            @Nullable String failCode,
            @Nullable String rentalStationStatus,
            @Nullable String loadType,
            boolean isInspection,
            boolean isReclassified,
            @Nullable String visitId,
            @Nullable String visitStatus,
            @Nullable String intakeId,
            int normalLoad,
            int brokenLoad,
            int extraCapacity,
            @Nullable OffsetDateTime settledAt) {}

    @Builder
    public record NotFound(
            String notFoundId,
            String bikeNo,
            String status,
            @Nullable String failCode,
            OffsetDateTime reportedAt,
            boolean isVisitClosed) {}
}
