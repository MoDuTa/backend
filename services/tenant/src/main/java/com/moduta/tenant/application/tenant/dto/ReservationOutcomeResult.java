package com.moduta.tenant.application.tenant.dto;

import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class ReservationOutcomeResult {
    private final long reservationNo;
    private final String status;
    private final @Nullable Long closedChangeNo;
}
