package com.moduta.billing.domain.pass;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 승계 이용권에 그대로 담을, 기존 이용권의 조건(D-BIL-31).
 *
 * @param rideMinutes 1회 이용 시간(분)
 * @param validDays 유효기간(일)
 * @param startedAt 원래 시작 시각. 쓰지 않은 이용권이면 null
 * @param expiresAt 원래 만료 시각. 쓰지 않은 이용권이면 null
 */
public record SuccessionTerms(
        String productName,
        int rideMinutes,
        int validDays,
        @Nullable OffsetDateTime startedAt,
        @Nullable OffsetDateTime expiresAt) {}
