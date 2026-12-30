package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 관리자가 확정한 대여 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DecidedRentalResponse {

    private final String rentalId;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime dueAt;
}
