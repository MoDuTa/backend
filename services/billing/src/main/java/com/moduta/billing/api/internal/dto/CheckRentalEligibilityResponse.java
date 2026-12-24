package com.moduta.billing.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-20 대여 자격 사전 확인 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CheckRentalEligibilityResponse {
    @JsonProperty("isEligible")
    private final boolean eligible;

    private final @Nullable String rejectReason;

    /** 여러 건을 더한 합계라 10진 문자열이다(API 명세서 1.2). */
    private final @Nullable String unpaidTotal;

    private final @Nullable String passId;
    private final @Nullable Integer rideMinutes;
    private final @Nullable String displayStatus;
    private final @Nullable OffsetDateTime expiresAt;
}
