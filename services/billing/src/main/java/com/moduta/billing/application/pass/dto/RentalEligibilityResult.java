package com.moduta.billing.application.pass.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-10 대여 자격 사전 확인. 자격이 없으면 사유만, 있으면 쓸 이용권만 채운다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RentalEligibilityResult {
    private final boolean isEligible;
    private final @Nullable String rejectReason;

    /** 전국 미납 합계(원). 미납으로 막혔을 때만 있다 */
    private final @Nullable Long unpaidTotal;

    private final @Nullable String passId;
    private final @Nullable Integer rideMinutes;
    private final @Nullable String displayStatus;
    private final @Nullable OffsetDateTime expiresAt;
}
