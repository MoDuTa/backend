package com.moduta.simulator.infra.client.rental.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-11 단말 사건 기록 수신의 응답. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeviceEventsClientResponse {
    private @Nullable Long ackSeq;
}
