package com.moduta.billing.application.pass.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시. 사용 기록과 그 이용권의 지금 값. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PassUsageResult {
    private final String rentRequestId;
    private final String status;
    private final String passId;
    private final @Nullable String rentalId;
    private final int rideMinutes;
    private final @Nullable OffsetDateTime expiresAt;
    private final @Nullable OffsetDateTime markedAt;
}
