package com.moduta.rental.regional.domain.device;

import org.jspecify.annotations.Nullable;

/**
 * 단말이 요청 하나를 실행한 기록. 상태 보고와 단말 응답에 실린다.
 *
 * @param deviceNonce 그 해제에 쓴 단말 난수. 상태 보고에는 없고, 단말이 원문을 지운 뒤의 응답에도 없다
 */
public record UnlockRecord(
        String requestId,
        boolean isExecuted,
        UnlockResult result,
        @Nullable String deviceNonce) {}
