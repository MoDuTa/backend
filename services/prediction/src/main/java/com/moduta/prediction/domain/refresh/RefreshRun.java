package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 회차 하나의 갱신 기록(ERD 3.9) */
public record RefreshRun(
        OffsetDateTime baseAt,
        String status,
        @Nullable String reason,
        int inputStationCount,
        int omittedStationCount,
        int noOpsCenterCount,
        boolean isUsageLagged,
        OffsetDateTime startedAt,
        @Nullable OffsetDateTime finishedAt) {}
