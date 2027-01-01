package com.moduta.billing.domain.opscase;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 건에 한 일 하나(ERD 3.17).
 *
 * @param actorId 시스템이 했으면 null
 * @param checkResult 원거래 대조 결과
 */
public record OpsCaseHistory(
        String action,
        String actorType,
        @Nullable String actorId,
        @Nullable String reason,
        @Nullable String checkResult,
        OffsetDateTime occurredAt) {}
