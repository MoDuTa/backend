package com.moduta.tenant.application.tenant.dto;

import java.time.Instant;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class ReservationResult {
    private final long reservationNo;
    private final String targetStatus;
    private final Instant effectiveAt;
    private final TenantFlagsResult flags;
}
