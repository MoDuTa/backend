package com.moduta.billing.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-21 이용권 사용 표시 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MarkPassUsageResponse {
    private final String rentRequestId;
    private final String status;
    private final String passId;
    private final int rideMinutes;
    private final @Nullable OffsetDateTime expiresAt;
    private final @Nullable OffsetDateTime markedAt;
}
