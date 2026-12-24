package com.moduta.tenant.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class ReservationResponse {
    private final long reservationNo;
    private final String targetStatus;
    private final OffsetDateTime effectiveAt;
    private final TenantFlagsResponse flags;
}
