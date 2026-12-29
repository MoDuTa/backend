package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 지역 rental이 알린 끝난 대여 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class EndedRide {
    private final String rideId;
    private final String tenantId;
    private final String userId;
    private final String bikeNo;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime dueAt;
    private final OffsetDateTime endedAt;
    private final String rentStationId;
    /** 반납으로 끝나지 않았으면 없다 */
    private final @Nullable String returnStationId;

    private final EndReason endReason;
}
