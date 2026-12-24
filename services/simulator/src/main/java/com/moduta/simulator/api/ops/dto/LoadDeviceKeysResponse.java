package com.moduta.simulator.api.ops.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-01 단말 키 파일 적재 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LoadDeviceKeysResponse {
    private final int loadedCount;
    private final int linkedCount;
    private final int waitingCount;
}
