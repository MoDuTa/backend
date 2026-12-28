package com.moduta.simulator.domain.device;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 이미 실행한 세션 키 요청과 그때 돌려준 증거(ERD 3.5). */
@Getter
@RequiredArgsConstructor
public final class SessionRequest {

    private final SessionRequestType requestType;
    private final byte[] proofTag;
    private final SignedValue evidence;

    /** 처음과 같은 요청인지. 세션이 끝나 세션 키가 없을 수 있으므로 저장한 태그와 비교한다. */
    public boolean isSame(SessionRequestType type, SessionProof proof) {
        return requestType == type && proof.hasTag(proofTag);
    }
}
