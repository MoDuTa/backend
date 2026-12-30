package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;

/** 목록의 정렬 키. 시민 목록은 종료 시각, 관리자 목록은 시작 시각이 앞이다. */
public record RideKey(OffsetDateTime at, String rideId) {}
