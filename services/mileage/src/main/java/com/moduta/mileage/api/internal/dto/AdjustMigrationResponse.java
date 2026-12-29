package com.moduta.mileage.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-MIL-13 이관 금액 정정 응답. */
@Getter
@Builder
public class AdjustMigrationResponse {

    private final String requestId;
    private final String adjustmentId;
    private final String migrationId;
    private final String userId;
    private final String outcome;
    private final @Nullable String rejectReason;
    private final @Nullable String linkedRequestId;
    private final @Nullable String linkedOutcome;
    private final long appliedVersion;
    private final long receivedVersion;
    private final @Nullable Integer pointsBefore;
    private final @Nullable Integer pointsAfter;
    private final @Nullable Integer diffPoints;
    private final @Nullable String availableBefore;
    private final @Nullable String availableAfter;
    private final @Nullable String migratedAvailable;
    private final @Nullable String heldAmount;
    private final @Nullable OffsetDateTime decidedAt;
}
