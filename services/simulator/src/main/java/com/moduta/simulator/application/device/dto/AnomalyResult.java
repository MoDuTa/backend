package com.moduta.simulator.application.device.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 켜진 이상 재현 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AnomalyResult {
    private final String anomalyType;
    private final OffsetDateTime turnedOnAt;
}
