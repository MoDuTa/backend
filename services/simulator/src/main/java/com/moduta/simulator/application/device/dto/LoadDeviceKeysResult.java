package com.moduta.simulator.application.device.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-01 단말 키 적재 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LoadDeviceKeysResult {
    private final int loadedCount;
    private final int linkedCount;
    /** 맞는 자전거 사본이 아직 없어 연결 대기로 둔 수 */
    private final int waitingCount;
}
