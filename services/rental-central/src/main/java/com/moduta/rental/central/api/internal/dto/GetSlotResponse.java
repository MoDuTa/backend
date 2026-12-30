package com.moduta.rental.central.api.internal.dto;

import com.moduta.rental.central.domain.slot.SlotStatus;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-47 대여 가능 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetSlotResponse {
    private final String userId;
    private final SlotStatus slotStatus;
    private final @Nullable SlotOccupantResponse occupant;
    private final @Nullable PendingFeeResponse pendingFee;
}
