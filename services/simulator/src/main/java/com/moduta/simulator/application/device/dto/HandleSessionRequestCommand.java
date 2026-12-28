package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.device.SessionProof;
import com.moduta.simulator.domain.device.SessionRequestType;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-09 세션 키 요청 처리. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class HandleSessionRequestCommand {
    private final String candidateId;
    private final SessionRequestType requestType;
    private final String rentalId;
    private final SessionProof proof;
}
