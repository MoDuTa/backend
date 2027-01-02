package com.moduta.settlement.domain.anomaly;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/** 이상 건을 고르는 조건(F-SET-06). 없는 조건은 보지 않는다. */
public record AnomalyFilter(
        @Nullable String tenantId,
        @Nullable LocalDate settlementMonth,
        @Nullable AnomalyTarget targetType,
        @Nullable AnomalyReason reason,
        @Nullable String targetId) {}
