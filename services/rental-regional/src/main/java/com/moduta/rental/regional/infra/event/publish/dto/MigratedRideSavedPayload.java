package com.moduta.rental.regional.infra.event.publish.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-RNT-12 이관 대여 저장 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MigratedRideSavedPayload {
    private final String historyId;
    private final String userId;
    private final String bikeNo;
    private final String rentStationId;
    private final String returnStationId;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime endedAt;
    private final String endReason;
    private final @Nullable Integer legacyFee;
    private final @Nullable String legacyFeeUnit;
}
