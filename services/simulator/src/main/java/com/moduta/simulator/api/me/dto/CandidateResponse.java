package com.moduta.simulator.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-12 근처 단말 찾기 응답 한 줄. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CandidateResponse {
    private final String candidateId;
    private final int rssi;
    private final int order;
}
