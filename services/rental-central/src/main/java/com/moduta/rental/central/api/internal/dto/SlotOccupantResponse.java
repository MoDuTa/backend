package com.moduta.rental.central.api.internal.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 자리를 차지한 대여 요청이나 대여 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SlotOccupantResponse {
    private final String tenantId;
    private final String rentRequestId;
}
