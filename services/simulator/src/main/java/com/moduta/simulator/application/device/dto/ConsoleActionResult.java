package com.moduta.simulator.application.device.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-SIM-05 시뮬레이터 상태 조회. 콘솔 조작 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ConsoleActionResult {
    private final String operatorId;
    private final String actionType;
    private final String targetType;
    private final @Nullable String targetId;
    private final @Nullable String bikeNo;
    private final @Nullable JsonNode detail;
    private final OffsetDateTime actedAt;
}
