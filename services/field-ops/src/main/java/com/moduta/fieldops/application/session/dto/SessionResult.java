package com.moduta.fieldops.application.session.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-05 배송기사 홈 조회·업무 시작·종료 결과. */
public final class SessionResult {
    private SessionResult() {}

    public record ActiveSession(
            String sessionId,
            String status,
            OffsetDateTime startedAt,
            @Nullable OffsetDateTime scheduledDepartureAt) {}

    public record Center(String centerId, String centerName, BigDecimal latitude, BigDecimal longitude) {}

    public record Today(int collectedQty, int deployedQty, int recoveredCount, int centerIntakeCount) {}

    public record NextVisit(
            String visitId,
            String placeType,
            @Nullable String stationId,
            @Nullable OffsetDateTime etaAt) {}

    public record Home(
            String driverId,
            String lockStatus,
            @Nullable ActiveSession session,
            @Nullable Center center,
            int normalLoad,
            int brokenLoad,
            int extraCapacity,
            int pendingScanCount,
            Today today,
            @Nullable NextVisit nextVisit,
            List<String> departureTimes,
            @Nullable OffsetDateTime nextDepartureAt,
            @Nullable OffsetDateTime closureScheduledAt) {
        public Home {
            departureTimes = List.copyOf(departureTimes);
        }
    }

    public record Started(
            String sessionId,
            String status,
            String centerId,
            OffsetDateTime startedAt,
            @Nullable OffsetDateTime scheduledDepartureAt,
            int normalLoad,
            int brokenLoad,
            boolean isRestored) {}

    public record Ended(
            String sessionId,
            String status,
            OffsetDateTime endedAt,
            String endReason,
            int releasedVisitCount,
            int normalLoad,
            int brokenLoad) {}
}
