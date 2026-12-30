package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 대여·반납 내역 상세의 차수별 요금 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RentalFeeResponse {
    private final int revision;
    private final int amount;
    private final String endReason;
    private final OffsetDateTime endedAt;
    private final @Nullable String correctionCause;
    private final OffsetDateTime confirmedAt;
    private final @Nullable String billingResult;
}
