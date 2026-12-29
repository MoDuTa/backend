package com.moduta.billing.domain.succession;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 아직 발급하지 않고 보관한 승계 이용권(R-BIL-08).
 *
 * @param successionId 저장 번호
 * @param sourceExpiresAt 원래 만료 시각. 쓰지 않은 이용권이면 null
 */
public record SuccessionWaiting(
        String successionId,
        String tenantId,
        String productName,
        int rideMinutes,
        int validDays,
        OffsetDateTime receivedAt,
        @Nullable OffsetDateTime sourceExpiresAt) {}
