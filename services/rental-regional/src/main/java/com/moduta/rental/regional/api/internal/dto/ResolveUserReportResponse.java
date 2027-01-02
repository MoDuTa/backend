package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-30 신고 처리 반영 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ResolveUserReportResponse {

    private final String reportId;
    private final String decisionId;
    private final String result;
    private final @Nullable String rejectCode;

    /** 확정한 결과인지. 다시 결정하면 새 번호로 오므로 언제나 참이다 */
    @JsonProperty("isFinal")
    private final boolean finalResult;

    private final String reportStatus;
    /** 이미 처리된 신고면 받아들인 결정 이력 번호와 처리 방식 */
    private final @Nullable String acceptedDecisionId;

    private final @Nullable String acceptedResolution;
    private final @Nullable RentalStateResponse rental;
    private final @Nullable FeeStateResponse fee;
    private final @Nullable BikeStateResponse bike;
    private final @Nullable OffsetDateTime resolvedAt;

    /** 처리한 뒤의 대여 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class RentalStateResponse {

        private final String rentalId;
        private final String status;
        private final @Nullable String endReason;
        private final @Nullable OffsetDateTime endedAt;
        private final @Nullable String returnStationId;
    }

    /** 처리한 뒤의 요금 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class FeeStateResponse {

        private final int feeRevision;
        private final int feeAmount;
        private final @Nullable String correctionCause;

        @JsonProperty("isFeeChanged")
        private final boolean feeChanged;
    }

    /** 처리한 뒤의 자전거 */
    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class BikeStateResponse {

        private final String bikeNo;
        private final String usageStatus;
        private final @Nullable String unrecoveredReason;
        private final @Nullable String currentStationId;
    }
}
