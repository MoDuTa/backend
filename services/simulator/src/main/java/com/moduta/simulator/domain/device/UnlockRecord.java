package com.moduta.simulator.domain.device;

import org.jspecify.annotations.Nullable;

/**
 * 상태 보고에 싣는 요청 하나의 해제 기록(D-SIM-17).
 *
 * @param result 해제를 실행하지 않았거나 결과를 남기지 못했으면 null
 */
public record UnlockRecord(
        String requestId, boolean isExecuted, @Nullable UnlockResult result) {}
