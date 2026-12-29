package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 철거 전에 보존한 차수별 요금(ERD 3.41) */
public record RideFeeRevision(
        int revision,
        int amount,
        EndReason endReason,
        OffsetDateTime endedAt,
        @Nullable String correctionCause,
        OffsetDateTime confirmedAt,
        @Nullable String billingResult) {}
