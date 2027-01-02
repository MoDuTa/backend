package com.moduta.rental.regional.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 대여 정보. 시작 시각과 반납 예정 시각 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RentalPeriodResponse {

    private final String rentalId;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime dueAt;
}
