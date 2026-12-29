package com.moduta.rental.regional.application.field.dto;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import org.jspecify.annotations.Nullable;

/**
 * 회수 실패 신고를 반영한 결과.
 *
 * @param rejectCode 반영했으면 없다
 */
public record ApplyRecoveryFailureResult(
        String failureReportId,
        @Nullable RejectCode rejectCode,
        @Nullable UsageStatus usageStatus,
        @Nullable String unrecoveredReason,
        @Nullable String currentStationId,
        @Nullable Boolean isLongUnrecovered) {}
