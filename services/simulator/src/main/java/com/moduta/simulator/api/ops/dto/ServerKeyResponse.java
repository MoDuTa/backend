package com.moduta.simulator.api.ops.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-09 지자체 하나의 단말 공통 설정. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ServerKeyResponse {
    private final String tenantId;

    @JsonProperty("isConfigured")
    private final boolean configured;

    private final List<String> signKeyIds;
    private final boolean hasSealKey;
}
