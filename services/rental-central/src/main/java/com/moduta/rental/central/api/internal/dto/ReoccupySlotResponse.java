package com.moduta.rental.central.api.internal.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-49 자리 다시 잡기 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReoccupySlotResponse {
    private final String result;
    private final @Nullable String rejectCode;
    private final @Nullable SlotOccupantResponse occupant;
}
