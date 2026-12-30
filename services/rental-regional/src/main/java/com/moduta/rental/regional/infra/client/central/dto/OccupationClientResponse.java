package com.moduta.rental.regional.infra.client.central.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-48·49 응답 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OccupationClientResponse {
    private @Nullable String result;
    private @Nullable String rejectCode;
    private SlotClientResponse.@Nullable Occupant occupant;
}
