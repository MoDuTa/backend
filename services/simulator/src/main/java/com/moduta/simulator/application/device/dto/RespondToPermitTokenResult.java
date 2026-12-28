package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.device.SignedValue;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-07 단말 응답 주기. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RespondToPermitTokenResult {

    /** API-SIM-13의 {@code result} */
    public enum Outcome {
        OK,
        NO_RESPONSE
    }

    private final Outcome result;
    private final @Nullable SignedValue deviceResponse;
    /** 미전송 사건이 없으면 null */
    private final @Nullable SignedValue sealedRecords;
}
