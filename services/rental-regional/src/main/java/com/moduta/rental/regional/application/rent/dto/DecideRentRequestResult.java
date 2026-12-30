package com.moduta.rental.regional.application.rent.dto;

import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rental.RentalPeriod;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 관리자 처리의 결과.
 *
 * @param rental 대여로 확정했을 때의 대여
 */
public record DecideRentRequestResult(
        String rentRequestId,
        RentRequestStatus status,
        @Nullable RentalPeriod rental,
        String decidedBy,
        OffsetDateTime decidedAt) {}
