package com.moduta.rental.central.domain.slot;

import org.jspecify.annotations.Nullable;

/**
 * 이용자 선점 자리 한 행.
 *
 * @param occupant 자리를 차지한 대여 요청이나 대여. 비어 있거나 탈퇴 잠금이면 없다
 */
public record UserSlot(SlotStatus status, @Nullable SlotOccupant occupant) {

    /** 이 대여 요청이 자리를 차지했는지 */
    public boolean isHeldBy(String rentRequestId) {
        return occupant != null && occupant.rentRequestId().equals(rentRequestId);
    }
}
