package com.moduta.rental.central.domain.slot;

import com.moduta.rental.central.domain.fee.PendingFee;
import org.jspecify.annotations.Nullable;

/**
 * 이용자가 새로 대여할 수 있는지 판정할 값. 자리와 막는 요금을 같은 순간에 읽은 것이다.
 *
 * @param occupant 자리를 차지한 대여 요청이나 대여. 비어 있거나 탈퇴 잠금이면 없다
 */
public record SlotAvailability(
        SlotStatus slotStatus,
        @Nullable SlotOccupant occupant,
        @Nullable PendingFee pendingFee) {}
