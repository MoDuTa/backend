package com.moduta.rental.regional.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-17 도난·분실 목록의 한 대 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListUnrecoveredBikesResponse {
    private final String bikeNo;
    private final String unrecoveredReason;
    private final OffsetDateTime unrecoveredAt;
    private final String causeType;
    private final @Nullable String causeId;
    private final @Nullable String lostCause;
    private final @Nullable String preLostStationId;
    private final @Nullable Double lastLatitude;
    private final @Nullable Double lastLongitude;
    private final @Nullable OffsetDateTime locatedAt;

    @JsonProperty("isSignalLost")
    private final boolean signalLost;

    @JsonProperty("isLongUnrecovered")
    private final boolean longUnrecovered;

    private final @Nullable OffsetDateTime recoveryFailedAt;
}
