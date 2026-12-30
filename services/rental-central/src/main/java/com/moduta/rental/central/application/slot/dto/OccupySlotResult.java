package com.moduta.rental.central.application.slot.dto;

import com.moduta.rental.central.domain.fee.PendingFee;
import com.moduta.rental.central.domain.slot.SlotOccupant;
import com.moduta.rental.central.domain.slot.SlotRejectCode;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 자리 잡기의 결과.
 *
 * @param rejectCode 거절한 이유. 잡았으면 없다
 * @param occupant 자리를 차지한 다른 대여. {@code SLOT_OCCUPIED}일 때만 있다
 * @param pendingFee 막는 요금. {@code FEE_PENDING}일 때만 있다
 * @param occupiedAt 자리에 들어온 시각. 거절했으면 없다
 */
public record OccupySlotResult(
        @Nullable SlotRejectCode rejectCode,
        @Nullable SlotOccupant occupant,
        @Nullable PendingFee pendingFee,
        @Nullable OffsetDateTime occupiedAt) {

    public static OccupySlotResult taken(OffsetDateTime occupiedAt) {
        return new OccupySlotResult(null, null, null, occupiedAt);
    }

    public static OccupySlotResult rejected(SlotRejectCode rejectCode) {
        return new OccupySlotResult(rejectCode, null, null, null);
    }

    public static OccupySlotResult occupiedBy(SlotOccupant occupant) {
        return new OccupySlotResult(SlotRejectCode.SLOT_OCCUPIED, occupant, null, null);
    }

    public static OccupySlotResult blockedBy(PendingFee pendingFee) {
        return new OccupySlotResult(SlotRejectCode.FEE_PENDING, null, pendingFee, null);
    }
}
