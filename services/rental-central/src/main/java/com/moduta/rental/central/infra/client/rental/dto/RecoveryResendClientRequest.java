package com.moduta.rental.central.infra.client.rental.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-46 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RecoveryResendClientRequest {
    private final String userId;
    private final String blockReason;
    private final String rentRequestId;
}
