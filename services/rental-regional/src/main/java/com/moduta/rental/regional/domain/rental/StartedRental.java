package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 확정한 대여(ERD 3.4). 대여 번호는 대여 요청 번호와 같다.
 *
 * @param startedAt 열림에 쓴 허가값의 발급 시각(R-RNT-04)
 * @param dueAt 반납 예정 시각
 */
public record StartedRental(
        String rentalId,
        @Nullable String userId,
        String bikeNo,
        String passId,
        String rentStationId,
        OffsetDateTime startedAt,
        OffsetDateTime dueAt) {}
