package com.moduta.simulator.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SIM-15 세션 키 요청 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SendSessionRequestResponse {
    private final String result;
    private final @Nullable String evidenceType;
    private final @Nullable String evidenceKind;
    private final @Nullable SignedValueResponse evidence;
}
