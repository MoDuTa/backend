package com.moduta.rental.regional.infra.client.central.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-54 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SwitchHandoverClientRequest {
    private final long endAppliedNo;
    private final int verifyRound;
    private final String action;
    private final String operatorId;
}
