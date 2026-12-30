package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 끝난 대여가 자리를 비울 때 담은 값.
 *
 * @param firstFeeAmount 종료하면서 확정한 요금. 요금 항목이 없어 그때 확정하지 못했으면 null이고, 나중에 확정해도 null이다(D-RNT-132)
 */
public record RentalEnd(
        String rentalId, OffsetDateTime endedAt, @Nullable Integer firstFeeAmount) {}
