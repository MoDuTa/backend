package com.moduta.simulator.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 단말이 서명한 값(Rent API 명세서 1.3). 두 값 모두 Base64다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SignedValueResponse {
    private final String signedPayload;
    private final String signature;
}
