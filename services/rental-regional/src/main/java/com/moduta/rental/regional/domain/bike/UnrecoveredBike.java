package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 도난·분실 목록의 자전거. 미회수가 된 시각과 원인은 가장 최근의 미회수 이력에서 읽는다(D-RNT-223). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UnrecoveredBike {
    private final String bikeNo;
    private final UnrecoveredReason unrecoveredReason;
    private final OffsetDateTime unrecoveredAt;
    private final String causeType;
    private final @Nullable String causeId;
    private final @Nullable String lostCause;
    private final @Nullable String preLostStationId;
    private final @Nullable Double lastLatitude;
    private final @Nullable Double lastLongitude;
    private final @Nullable OffsetDateTime locatedAt;
    private final boolean signalLost;
    private final boolean longUnrecovered;
    private final @Nullable OffsetDateTime recoveryFailedAt;
}
