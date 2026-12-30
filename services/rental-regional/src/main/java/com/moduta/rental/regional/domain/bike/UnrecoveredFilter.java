package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 도난·분실 목록의 조건. null이면 거르지 않는다.
 *
 * @param startsAt 이때부터 미회수가 된 것
 * @param endsBefore 이보다 앞서 미회수가 된 것
 */
public record UnrecoveredFilter(
        @Nullable UnrecoveredReason reason,
        @Nullable Boolean isLongUnrecovered,
        OffsetDateTime startsAt,
        OffsetDateTime endsBefore) {}
