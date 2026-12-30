package com.moduta.rental.central.application.slot.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 자리 잡기 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OccupySlotCommand {
    private final String userId;
    private final String tenantId;
    private final String rentRequestId;
}
