package com.moduta.rental.regional.api.device.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-11, API-RNT-12 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReceiveDeviceMessageResponse {
    private final long ackSeq;
    private final List<Long> discardedSeqs;
}
