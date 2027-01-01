package com.moduta.simulator.api.ops.dto;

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
public class AnomalyTargetResponse {
    private final String targetId;
    private final String outcome;
    private final @Nullable OffsetDateTime turnedOnAt;
}
