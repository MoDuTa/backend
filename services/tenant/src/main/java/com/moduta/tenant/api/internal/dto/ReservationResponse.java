package com.moduta.tenant.api.internal.dto;

import java.time.Instant;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class ReservationResponse {
    private final long reservationNo;
    private final String targetStatus;
    private final Instant effectiveAt;
    private final TenantFlagsResponse flags;
}
