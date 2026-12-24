package com.moduta.simulator.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 켜진 이상 재현 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AnomalyResponse {
    private final String anomalyType;
    private final OffsetDateTime turnedOnAt;
}
