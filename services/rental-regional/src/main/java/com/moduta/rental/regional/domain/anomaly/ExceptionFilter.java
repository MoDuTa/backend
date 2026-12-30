package com.moduta.rental.regional.domain.anomaly;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 예외 목록의 조건.
 *
 * @param startsAt 이때부터 생긴 것
 * @param endsBefore 이보다 앞서 생긴 것
 */
public record ExceptionFilter(
        @Nullable ExceptionKind kind,
        @Nullable AnomalyType anomalyType,
        ExceptionStatus status,
        OffsetDateTime startsAt,
        OffsetDateTime endsBefore) {}
