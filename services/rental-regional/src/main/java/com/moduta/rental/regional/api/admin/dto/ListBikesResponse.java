package com.moduta.rental.regional.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-15 자전거 목록의 한 대 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListBikesResponse {
    private final String bikeNo;
    private final String usageStatus;
    private final @Nullable String unrecoveredReason;
    private final @Nullable String currentStationId;
    private final @Nullable Double lastLatitude;
    private final @Nullable Double lastLongitude;
    private final @Nullable OffsetDateTime locatedAt;

    @JsonProperty("isSignalLost")
    private final boolean signalLost;

    private final @Nullable OffsetDateTime lteReceivedAt;

    @JsonProperty("isLongUnrecovered")
    private final boolean longUnrecovered;

    @JsonProperty("hasPendingRestriction")
    private final boolean pendingRestriction;
}
