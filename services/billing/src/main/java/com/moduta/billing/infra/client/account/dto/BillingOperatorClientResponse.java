package com.moduta.billing.infra.client.account.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-ACC-64 응답의 한 줄 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BillingOperatorClientResponse {
    private @Nullable String accountId;
    private @Nullable String status;
    private @Nullable Long stateVersion;
}
