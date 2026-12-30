package com.moduta.rental.regional.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-06 대여 결과 확인 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReadRentRequestResponse {

    private final String rentRequestId;
    private final String status;
    private final @Nullable String badge;
    private final @Nullable RentalPeriodResponse rental;
    private final @Nullable String failReason;
    private final boolean canReportUnlockFailure;
}
