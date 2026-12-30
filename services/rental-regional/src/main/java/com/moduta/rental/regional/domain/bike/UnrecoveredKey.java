package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;

/** 도난·분실 목록의 정렬 키 */
public record UnrecoveredKey(OffsetDateTime unrecoveredAt, String bikeNo) {}
