package com.moduta.rental.central.api.internal.dto;

import com.moduta.rental.central.api.NumberPattern;
import com.moduta.rental.central.application.history.dto.SwitchHandoverCommand.Action;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-54 조회 전환 기록 요청 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SwitchHandoverRequest {

    @NotNull
    @PositiveOrZero
    private @Nullable Long endAppliedNo;

    @NotNull
    @Positive
    private @Nullable Integer verifyRound;

    @NotNull
    private @Nullable Action action;

    @NotNull
    @Pattern(regexp = NumberPattern.USER_ID)
    private @Nullable String operatorId;
}
