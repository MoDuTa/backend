package com.moduta.prediction.api.ops.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PRD-05 갱신 기록 목록 조회 응답의 회차 하나 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListRefreshRunsResponse {
    private final OffsetDateTime baseAt;
    private final String status;
    private final @Nullable String reason;
    private final int inputStationCount;
    private final int omittedStationCount;
    private final int noOpsCenterCount;

    @JsonProperty("isUsageLagged")
    private final boolean usageLagged;

    private final OffsetDateTime startedAt;
    private final @Nullable OffsetDateTime finishedAt;
    private final List<Call> calls;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Call {
        private final String apiType;
        private final String status;
        private final @Nullable String reason;
        private final @Nullable String requestId;
        private final @Nullable Long policySeq;
        private final @Nullable String requestType;
        private final @Nullable String bundleVersion;
        private final int attemptCount;
        private final @Nullable Integer responseMs;

        @JsonProperty("isPartial")
        private final boolean partial;

        private final int resultStationCount;
        private final int heldStationCount;
        private final int standardStationCount;
        private final int planStationCount;
        private final int payStationCount;
        private final @Nullable String stateAfter;

        @JsonProperty("isStateChanged")
        private final boolean stateChanged;

        private final @Nullable OffsetDateTime finishedAt;
    }
}
