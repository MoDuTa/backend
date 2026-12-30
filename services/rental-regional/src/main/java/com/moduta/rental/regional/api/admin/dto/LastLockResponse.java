package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 대여·반납 내역 상세의 마지막 잠금 판정 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LastLockResponse {
    private final OffsetDateTime lockedAt;
    private final String result;
    private final @Nullable String denyReason;
    private final @Nullable String stationId;
    private final @Nullable Integer distanceM;
}
