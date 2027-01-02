package com.moduta.rental.regional.infra.client.central.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-50 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RecoveryClientRequest {
    private final String userId;
    private final String blockReason;
    private final String originTenantId;
    private final String rentRequestId;
}
