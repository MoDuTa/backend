package com.moduta.simulator.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** API-SIM-11 콘솔 조작 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ConsoleActionResponse {
    private final String operatorId;
    private final String actionType;
    private final String targetType;
    private final @Nullable String targetId;
    private final @Nullable String bikeNo;
    private final @Nullable JsonNode detail;
    private final OffsetDateTime actedAt;
}
