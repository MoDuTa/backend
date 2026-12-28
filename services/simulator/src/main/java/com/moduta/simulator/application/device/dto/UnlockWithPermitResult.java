package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.device.SignedValue;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-08 허가값으로 잠금 풀기. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UnlockWithPermitResult {

    /** API-SIM-14의 {@code result} */
    public enum Outcome {
        OK,
        REJECTED,
        NOT_EXECUTED,
        NO_RESPONSE
    }

    private final Outcome result;
    /** {@code OK}일 때만 */
    private final @Nullable SignedValue unlockResult;
    /** {@code NOT_EXECUTED}일 때만 */
    private final @Nullable SignedValue notExecutedProof;
}
