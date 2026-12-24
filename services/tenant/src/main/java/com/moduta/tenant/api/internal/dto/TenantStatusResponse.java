package com.moduta.tenant.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantStatusResponse {
    private final String tenantId;
    private final String operationStatus;
    private final TenantFlagsResponse flags;
    private final long appliedNo;
    private final OffsetDateTime appliedAt;
    private final @Nullable OffsetDateTime firstActivatedAt;
    private final long latestChangeNo;
    private final @Nullable ReservationResponse reservation;
    private final @Nullable String terminationType;
    private final @Nullable OffsetDateTime endedAt;
    private final @Nullable OffsetDateTime cleanupCompletedAt;
    private final @Nullable ReservationOutcomeResponse reservationResult;
    private final OffsetDateTime checkedAt;
}
