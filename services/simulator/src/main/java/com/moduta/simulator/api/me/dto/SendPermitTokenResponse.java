package com.moduta.simulator.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SIM-13 허가 토큰 전달 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SendPermitTokenResponse {
    private final String result;
    private final @Nullable SignedValueResponse deviceResponse;
    private final @Nullable SignedValueResponse sealedRecords;
}
