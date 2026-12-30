package com.moduta.rental.regional.domain.anomaly;

import java.time.OffsetDateTime;

/** 예외 목록의 정렬 키 */
public record ExceptionKey(OffsetDateTime occurredAt, String exceptionId) {}
