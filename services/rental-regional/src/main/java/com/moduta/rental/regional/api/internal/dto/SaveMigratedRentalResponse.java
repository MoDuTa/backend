package com.moduta.rental.regional.api.internal.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-44 이관 대여 저장 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SaveMigratedRentalResponse {
    private final String reflectRequestId;
    private final String outcome;
    private final @Nullable String rejectReason;
    private final @Nullable List<String> heldFields;
    private final @Nullable String historyId;
    private final @Nullable MigratedRentalResponse saved;
}
