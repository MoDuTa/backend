package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.device.PermitPurpose;
import lombok.Builder;
import lombok.Getter;

/** 서버 서명을 확인한 허가값(Rent API 명세서 1.3). */
@Getter
@Builder
final class Permit {

    private final PermitPurpose purpose;
    private final String rentalId;
    private final String requestId;
    /** 서명 대상에 적힌 문자열 그대로. 세션 키를 풀 때 이 문자열을 쓴다. */
    private final String encodedNonce;

    private final byte[] deviceNonce;
    private final byte[] sessionKeyEnc;
    private final int sessionValidSeconds;
    private final long ackSeq;
}
