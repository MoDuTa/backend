package com.moduta.simulator.application.device.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-01 단말 키 적재 A1, F-SIM-05 시뮬레이터 상태 조회. 지자체 하나에 저장된 서버 공개키. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ServerKeyResult {
    private final String tenantId;
    /** 배포 설정의 지자체 목록에 있는지 */
    private final boolean isConfigured;

    private final List<String> signKeyIds;
    private final boolean hasSealKey;
}
