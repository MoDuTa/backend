package com.moduta.rental.central.application.slot.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 자리 다시 잡기 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReoccupySlotCommand {
    private final String userId;
    private final String tenantId;
    private final String rentRequestId;
    /** 한 대여 요청이 자리를 다시 잡거나 해제한 순서(D-RNT-211) */
    private final int slotSeq;
}
