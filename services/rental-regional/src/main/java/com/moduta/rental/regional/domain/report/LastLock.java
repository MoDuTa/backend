package com.moduta.rental.regional.domain.report;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 그 대여의 마지막 잠금 판정(ERD 3.9). 판정에 쓴 위치는 담지 않는다. */
public record LastLock(
        EventOrder order,
        OffsetDateTime lockedAt,
        String result,
        @Nullable String denyReason,
        @Nullable String stationId,
        @Nullable Integer distanceM) {}
