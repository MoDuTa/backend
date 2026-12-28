package com.moduta.simulator.infra.client.rental.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-11 단말 사건 기록 수신의 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DeviceEventsClientRequest {
    private final String deviceKey;
    private final String signedPayload;
    private final String signature;
    private final List<SignedValueClientRequest> events;
}
