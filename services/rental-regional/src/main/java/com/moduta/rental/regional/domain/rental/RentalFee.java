package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 차수별 확정 요금(ERD 3.5) */
public record RentalFee(
        int revision,
        int amount,
        EndReason endReason,
        OffsetDateTime endedAt,
        @Nullable String correctionCause,
        OffsetDateTime confirmedAt,
        @Nullable String billingResult) {}
