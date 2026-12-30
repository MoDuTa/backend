package com.moduta.rental.regional.infra.client.central.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-48 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OccupationClientRequest {
    private final String tenantId;
    private final String rentRequestId;
}
