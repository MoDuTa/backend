package com.moduta.rental.regional.infra.client.billing.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-BIL-21 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PassUsageClientRequest {
    private final String rentRequestId;
    private final String userId;
    private final String tenantId;
    private final String passId;
}
