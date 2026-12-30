package com.moduta.rental.central.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-48 자리 잡기 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OccupySlotResponse {
    private final String result;
    private final @Nullable String rejectCode;
    private final @Nullable SlotOccupantResponse occupant;
    private final @Nullable PendingFeeResponse pendingFee;
    private final @Nullable OffsetDateTime occupiedAt;
}
