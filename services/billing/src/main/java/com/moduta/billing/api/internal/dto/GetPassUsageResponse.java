package com.moduta.billing.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-22 사용 표시 진행 결과 확인 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetPassUsageResponse {
    private final String rentRequestId;
    private final String status;
    private final String passId;
    private final @Nullable String rentalId;
    private final int rideMinutes;
    private final @Nullable OffsetDateTime expiresAt;
}
