package com.moduta.simulator.application.device.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-05 시뮬레이터 상태 조회. 가상 비콘을 찾는 조건. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListBeaconsCommand {
    private final @Nullable String tenantId;
    private final @Nullable String stationId;
    private final @Nullable String cursor;
    private final int size;
}
