package com.moduta.simulator.api.ops.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-02 단말 공통 설정 입력 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReplaceServerKeysResponse {
    private final String tenantId;
    private final List<String> signKeyIds;
    private final boolean hasSealKey;
}
