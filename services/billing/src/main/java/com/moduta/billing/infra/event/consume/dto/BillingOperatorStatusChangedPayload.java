package com.moduta.billing.infra.event.consume.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-ACC-08 청구 운영 담당자 계정 상태 변경 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BillingOperatorStatusChangedPayload {
    private @Nullable String accountId;
    private @Nullable String status;
    private @Nullable Long stateVersion;
}
