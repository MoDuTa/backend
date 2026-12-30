package com.moduta.rental.central.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-24 이용 내역 목록의 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListRidesResponse {
    private final String rideId;
    private final String tenantId;
    private final @Nullable String bikeNo;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime endedAt;
    private final @Nullable String rentStationId;
    private final @Nullable String returnStationId;
    private final @Nullable String endReason;
    private final @Nullable Integer feeAmount;
    private final @Nullable String legacyFeeUnit;
    private final @Nullable String detailSource;
}
