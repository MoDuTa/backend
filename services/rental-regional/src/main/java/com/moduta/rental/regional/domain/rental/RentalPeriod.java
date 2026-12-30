package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;

/**
 * 시민에게 보여 줄 대여의 시작과 반납 예정 시각.
 *
 * @param dueAt 시작 시각에 1회 이용 시간을 더한 시각
 */
public record RentalPeriod(String rentalId, OffsetDateTime startedAt, OffsetDateTime dueAt) {}
