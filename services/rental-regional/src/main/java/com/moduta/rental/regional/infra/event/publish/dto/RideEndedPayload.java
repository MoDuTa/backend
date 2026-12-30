package com.moduta.rental.regional.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-RNT-03 대여 종료 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RideEndedPayload {
    private final String rentalId;
    private final String userId;
    private final String bikeNo;
    private final OffsetDateTime startedAt;
    private final String rentStationId;
    private final OffsetDateTime dueAt;
    private final OffsetDateTime endedAt;
    private final @Nullable String returnStationId;
    private final String endReason;

    @JsonProperty("isLateReturn")
    private final boolean lateReturn;

    @JsonProperty("isNoCharge")
    private final boolean noCharge;

    @JsonProperty("isCorrection")
    private final boolean correction;
}
