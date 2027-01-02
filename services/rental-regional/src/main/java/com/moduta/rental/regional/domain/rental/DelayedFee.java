package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;

/** 요금 반영 지연 이상 건을 남길 대여와, 늦어진 가장 큰 차수 */
public record DelayedFee(String rentalId, String bikeNo, int revision, OffsetDateTime confirmedAt) {}
