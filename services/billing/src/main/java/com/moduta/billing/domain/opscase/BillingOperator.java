package com.moduta.billing.domain.opscase;

import org.jspecify.annotations.Nullable;

/**
 * 청구 담당 계정의 상태 사본(ERD 3.18).
 *
 * @param isBlocked 같은 버전에 다른 상태가 와서 확인할 때까지 막았는지
 */
public record BillingOperator(String accountId, OperatorStatus status, long stateVersion, boolean isBlocked) {

    /** 배정받거나 배정된 건을 처리할 수 있는지 */
    public boolean canHandle() {
        return status == OperatorStatus.ACTIVE && !isBlocked;
    }

    /** 로그인했을 때의 버전이 지금 버전인지. 그사이 중지됐다가 재개된 계정의 옛 로그인을 거른다. */
    public boolean isLoggedInWith(@Nullable Long loginVersion) {
        return loginVersion != null && loginVersion == stateVersion;
    }
}
