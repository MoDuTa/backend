package com.moduta.rental.regional.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-03 대여 승인 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApproveRentResponse {

    private final String result;
    private final String rentRequestId;
    private final @Nullable SignedTextResponse permit;
    private final @Nullable String sessionKey;
    private final @Nullable OffsetDateTime permitIssuedAt;
    private final @Nullable OffsetDateTime deliverBy;
    private final OffsetDateTime attemptDeadlineAt;
    private final String passId;
    private final int rideMinutes;
    private final @Nullable RentalPeriodResponse rental;
}
