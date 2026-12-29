package com.moduta.rental.regional.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-44·45의 저장한 값({@code saved}) */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MigratedRentalResponse {
    private final @Nullable String userId;
    private final String tenantId;
    private final String legacyOrgId;
    private final String legacyRentalId;
    private final String bikeNo;
    private final String rentStationId;
    private final String returnStationId;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime endedAt;
    private final String endReason;
    private final @Nullable Integer legacyFee;
    private final @Nullable String legacyFeeUnit;
    /** 처음 저장한 시각 */
    private final OffsetDateTime savedAt;
}
