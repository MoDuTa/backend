package com.moduta.rental.central.application.slot.dto;

import com.moduta.rental.central.domain.slot.SlotOccupant;
import com.moduta.rental.central.domain.slot.SlotRejectCode;
import org.jspecify.annotations.Nullable;

/**
 * 자리 다시 잡기의 결과.
 *
 * @param rejectCode 거절한 이유. 잡았으면 없다
 * @param occupant 자리를 차지한 다른 대여. {@code SLOT_OCCUPIED}일 때만 있다
 */
public record ReoccupySlotResult(
        @Nullable SlotRejectCode rejectCode, @Nullable SlotOccupant occupant) {

    public static ReoccupySlotResult taken() {
        return new ReoccupySlotResult(null, null);
    }

    public static ReoccupySlotResult rejected(SlotRejectCode rejectCode) {
        return new ReoccupySlotResult(rejectCode, null);
    }

    public static ReoccupySlotResult occupiedBy(SlotOccupant occupant) {
        return new ReoccupySlotResult(SlotRejectCode.SLOT_OCCUPIED, occupant);
    }
}
