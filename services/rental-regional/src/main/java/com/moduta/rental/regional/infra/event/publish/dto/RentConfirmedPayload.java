package com.moduta.rental.regional.infra.event.publish.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** EV-RNT-01 대여 확정 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RentConfirmedPayload {
    private final String rentalId;
    private final String rentRequestId;
    private final String userId;
    private final String passId;
    private final String bikeNo;
    private final String rentStationId;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime dueAt;
}
