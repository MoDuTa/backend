package com.moduta.billing.domain.arrears;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 한 지자체에서 본 회원별 미납 합계(원)와 건수.
 *
 * @param lastOccurredAt 가장 최근 미납이 생긴 시각. 납부·취소된 미납도 센다. 미납이 있었던 적이 없으면 null
 */
public record UserUnpaidTotal(
        String userId, long amount, long count, @Nullable OffsetDateTime lastOccurredAt) {}
