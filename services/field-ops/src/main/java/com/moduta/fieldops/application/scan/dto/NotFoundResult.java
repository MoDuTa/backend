package com.moduta.fieldops.application.scan.dto;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-FOP-08 자전거별 현장 미발견 보고 결과. */
public record NotFoundResult(
        String notFoundId,
        String bikeNo,
        String status,
        @Nullable String failCode,
        OffsetDateTime reportedAt,
        boolean isVisitClosed) {}
