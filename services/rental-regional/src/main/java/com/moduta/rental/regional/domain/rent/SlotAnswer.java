package com.moduta.rental.regional.domain.rent;

import org.jspecify.annotations.Nullable;

/**
 * 자리 잡기와 다시 잡기의 답.
 *
 * @param rejection 자리를 잡았으면 null
 * @param occupant 다른 대여 요청이나 대여가 자리에 있으면 그 번호
 */
public record SlotAnswer(
        @Nullable SlotRejection rejection, @Nullable SlotHolder occupant) {

    public static final SlotAnswer TAKEN = new SlotAnswer(null, null);

    public boolean isTaken() {
        return rejection == null;
    }
}
