package com.moduta.simulator.domain.copy;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 지자체와 원본 하나의 사본 대조 기록(ERD 3.12). */
public record CopySync(
        String tenantId,
        CopySource source,
        OffsetDateTime nextSyncAt,
        @Nullable OffsetDateTime lastSyncedAt,
        int failCount) {}
