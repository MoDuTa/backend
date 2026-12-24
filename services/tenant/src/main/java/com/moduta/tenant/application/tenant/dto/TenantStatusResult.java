package com.moduta.tenant.application.tenant.dto;

import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantStatusResult {
    private final String tenantId;
    private final String operationStatus;
    private final TenantFlagsResult flags;
    private final long appliedNo;
    private final Instant appliedAt;
    private final @Nullable Instant firstActivatedAt;
    private final long latestChangeNo;
    private final @Nullable ReservationResult reservation;
    private final @Nullable String terminationType;
    private final @Nullable Instant endedAt;
    private final @Nullable Instant cleanupCompletedAt;
    private final @Nullable ReservationOutcomeResult reservationResult;
    private final Instant checkedAt;
}
