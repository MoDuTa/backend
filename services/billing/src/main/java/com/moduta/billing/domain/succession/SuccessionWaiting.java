package com.moduta.billing.domain.succession;

import com.moduta.billing.domain.pass.SuccessionTerms;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 아직 발급하지 않고 보관한 승계 이용권(R-BIL-08).
 *
 * @param requestId 반영 요청 번호
 * @param successionId 저장 번호
 * @param sourceStartedAt 원래 시작 시각. 쓰지 않은 이용권이면 null
 * @param sourceExpiresAt 원래 만료 시각. 쓰지 않은 이용권이면 null
 */
public record SuccessionWaiting(
        String requestId,
        String successionId,
        String tenantId,
        String productName,
        int rideMinutes,
        int validDays,
        OffsetDateTime receivedAt,
        @Nullable OffsetDateTime sourceStartedAt,
        @Nullable OffsetDateTime sourceExpiresAt) {

    /** 기다리는 동안에도 원래 기한은 늘리지 않는다. */
    public boolean isExpired(Instant now) {
        return sourceExpiresAt != null && !sourceExpiresAt.toInstant().isAfter(now);
    }

    public SuccessionTerms terms() {
        return new SuccessionTerms(productName, rideMinutes, validDays, sourceStartedAt, sourceExpiresAt);
    }
}
