package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 철거 전에 보존한 신고와 처리 결과(ERD 3.42) */
public record RideReport(
        String reportId,
        String reportType,
        OffsetDateTime reportedAt,
        String status,
        @Nullable String resolution,
        @Nullable OffsetDateTime resolvedAt) {}
