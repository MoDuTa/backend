package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.anomaly.AnomalyOutcome;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 대상 하나의 이상 재현 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AnomalyTargetResult {
    private final String targetId;
    private final AnomalyOutcome outcome;
    /** 지금 켜져 있을 때만 */
    private final @Nullable OffsetDateTime turnedOnAt;
}
