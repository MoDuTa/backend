package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 회차 안의 예측 API 호출 하나의 기록(ERD 3.23) */
public record RefreshCall(
        OffsetDateTime baseAt,
        ApiType apiType,
        String status,
        @Nullable String reason,
        @Nullable String requestId,
        @Nullable Long policySeq,
        @Nullable String requestType,
        @Nullable String bundleVersion,
        int attemptCount,
        @Nullable Integer responseMs,
        boolean isPartial,
        int resultStationCount,
        int heldStationCount,
        int standardStationCount,
        int planStationCount,
        int payStationCount,
        @Nullable String stateAfter,
        boolean isStateChanged,
        @Nullable OffsetDateTime finishedAt) {}
