package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 인수 검증에서 조회해 볼 이용 내역(D-RNT-201)
 *
 * @param startedAt 요금만 먼저 받은 행은 없다
 */
public record RideCheckTarget(
        String rideId, @Nullable String userId, @Nullable OffsetDateTime startedAt) {}
