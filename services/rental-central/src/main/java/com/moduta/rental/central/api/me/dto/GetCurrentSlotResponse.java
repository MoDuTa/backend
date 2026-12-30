package com.moduta.rental.central.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-23 진행 중 대여 위치 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetCurrentSlotResponse {
    private final String tenantId;
    private final String rentRequestId;
    private final OffsetDateTime occupiedAt;
}
