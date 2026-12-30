package com.moduta.rental.regional.infra.client.central.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-49 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReoccupationClientRequest {
    private final String tenantId;
    private final String rentRequestId;
    private final int slotSeq;
}
