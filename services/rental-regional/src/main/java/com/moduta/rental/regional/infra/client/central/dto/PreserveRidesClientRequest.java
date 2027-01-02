package com.moduta.rental.regional.infra.client.central.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-52 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PreserveRidesClientRequest {
    private final long endAppliedNo;
    private final List<Ride> rides;

    /** 대여나 이관 대여 한 건 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Ride {
        private final String rideId;
        private final @Nullable String userId;
        private final String bikeNo;
        private final OffsetDateTime startedAt;
        private final @Nullable OffsetDateTime dueAt;
        private final OffsetDateTime endedAt;
        private final String rentStationId;
        private final @Nullable String returnStationId;
        private final @Nullable String rentStationName;
        private final @Nullable String returnStationName;
        private final String endReason;

        @JsonProperty("isLateReturn")
        private final @Nullable Boolean lateReturn;

        private final int feeRevision;
        private final @Nullable Integer feeAmount;
        private final @Nullable String legacyFeeUnit;
        private final List<Fee> fees;
        private final List<Report> reports;
        private final OffsetDateTime retainUntil;
    }

    /** 차수별 확정 요금 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Fee {
        private final int revision;
        private final int amount;
        private final String endReason;
        private final OffsetDateTime endedAt;
        private final @Nullable String correctionCause;
        private final OffsetDateTime confirmedAt;
        private final @Nullable String billingResult;
    }

    /** 이용자 신고와 처리 결과 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Report {
        private final String reportId;
        private final String reportType;
        private final OffsetDateTime reportedAt;
        private final String status;
        private final @Nullable String resolution;
        private final @Nullable OffsetDateTime resolvedAt;
    }
}
