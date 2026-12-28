package com.moduta.simulator.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SIM-14 허가값 전달 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SendPermitResponse {
    private final String result;
    private final @Nullable SignedValueResponse unlockResult;
    private final @Nullable SignedValueResponse notExecutedProof;
}
