package com.moduta.rental.regional.api.internal.dto;

import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-40의 하루 건수 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DailyCountResponse {
    private final LocalDate date;
    private final int endedCount;
}
