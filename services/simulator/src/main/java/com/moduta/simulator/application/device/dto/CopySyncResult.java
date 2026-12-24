package com.moduta.simulator.application.device.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-05 시뮬레이터 상태 조회. 지자체와 원본 하나의 사본 대조 기록. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CopySyncResult {
    private final String tenantId;
    private final String source;
    private final @Nullable OffsetDateTime lastSyncedAt;
    private final int failCount;
}
