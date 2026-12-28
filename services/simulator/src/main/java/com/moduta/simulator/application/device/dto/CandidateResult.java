package com.moduta.simulator.application.device.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-06 근처 단말 찾기. 후보 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CandidateResult {
    private final String candidateId;
    private final int rssi;
    private final int order;
}
