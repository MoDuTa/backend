package com.moduta.billing.domain.opscase;

import org.jspecify.annotations.Nullable;

/**
 * account가 준 청구 담당 계정의 상태(EV-ACC-08, API-ACC-64).
 *
 * @param stateVersion 상태가 바뀔 때마다 오르는 계정 상태 버전
 */
public record OperatorState(String accountId, OperatorStatus status, long stateVersion) {

    /**
     * 받은 값으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값이 왔을 때
     */
    public static OperatorState of(@Nullable String accountId, @Nullable String status, @Nullable Long stateVersion) {
        if (accountId == null || accountId.isBlank() || status == null || stateVersion == null || stateVersion < 0) {
            throw new IllegalArgumentException("청구 담당 계정의 상태에 필요한 값이 없습니다: " + accountId);
        }
        return new OperatorState(accountId, OperatorStatus.valueOf(status), stateVersion);
    }
}
