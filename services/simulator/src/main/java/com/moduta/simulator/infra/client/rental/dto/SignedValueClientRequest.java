package com.moduta.simulator.infra.client.rental.dto;

import com.moduta.simulator.domain.device.SignedValue;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 단말이 서명한 사건 한 건. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SignedValueClientRequest {
    private final String signedPayload;
    private final String signature;

    public static SignedValueClientRequest from(SignedValue value) {
        return builder()
                .signedPayload(value.encodedPayload())
                .signature(value.encodedSignature())
                .build();
    }
}
