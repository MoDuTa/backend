package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;

/** 대여·반납 내역 목록의 정렬 키 */
public record RentalKey(OffsetDateTime startedAt, String rentalId) {}
