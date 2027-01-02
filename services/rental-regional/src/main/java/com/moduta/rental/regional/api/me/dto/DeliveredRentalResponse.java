package com.moduta.rental.regional.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-04가 돌려주는 대여의 지금 상태. 끝나지 않았으면 종료 값이 없다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DeliveredRentalResponse {

    private final String rentalId;
    private final String status;
    private final @Nullable String usageStatus;
    private final @Nullable OffsetDateTime endedAt;
    private final @Nullable String returnStationId;
    private final @Nullable Integer feeAmount;
}
