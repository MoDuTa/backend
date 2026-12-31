package com.moduta.settlement.domain.anomaly;

import com.moduta.settlement.domain.RecordSource;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * 저장해 둔 이상 건 하나. 컬럼은 ERD 3.6에 있다.
 *
 * @param received 받은 값 그대로
 * @param seenCount 같은 대상의 같은 까닭으로 받은 횟수
 */
public record SavedAnomaly(
        long anomalyId,
        AnomalyTarget targetType,
        String targetId,
        AnomalyReason reason,
        @Nullable String paymentId,
        @Nullable String paymentItemId,
        @Nullable String tenantId,
        @Nullable LocalDate settlementMonth,
        JsonNode received,
        RecordSource source,
        OffsetDateTime firstSeenAt,
        OffsetDateTime lastSeenAt,
        int seenCount) {}
