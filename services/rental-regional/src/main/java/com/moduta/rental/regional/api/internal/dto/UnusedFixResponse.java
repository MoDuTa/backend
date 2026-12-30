package com.moduta.rental.regional.api.internal.dto;

import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-42의 미이용 정정 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UnusedFixResponse {
    private final String rentalId;
    private final LocalDate originalStartDate;
}
