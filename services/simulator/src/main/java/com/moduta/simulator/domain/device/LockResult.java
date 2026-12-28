package com.moduta.simulator.domain.device;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 가상 단말의 마지막 잠금 결과(ERD 3.7). */
@Getter
@RequiredArgsConstructor
public final class LockResult {

    private final @Nullable String rentalId;
    /** 이 잠금 결과를 받아 갈 수 있는 세션 키. 잠글 때 세션에 키가 없었으면 null */
    private final byte @Nullable [] verifyKeyEnc;

    private final SignedValue signed;
}
