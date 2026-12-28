package com.moduta.fieldops.api.driver.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/** F-FOP-05 배송기사 홈·업무 세션 응답. */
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
}
