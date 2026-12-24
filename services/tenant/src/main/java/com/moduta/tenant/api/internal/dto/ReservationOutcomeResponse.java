package com.moduta.tenant.api.internal.dto;

import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class ReservationOutcomeResponse {
    private final long reservationNo;
    private final String status;
    private final @Nullable Long closedChangeNo;
}
