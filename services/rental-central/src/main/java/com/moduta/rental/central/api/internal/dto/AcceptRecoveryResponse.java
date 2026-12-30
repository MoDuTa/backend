package com.moduta.rental.central.api.internal.dto;

import lombok.Getter;

/** API-RNT-50 다른 지역 건 복구 요청 응답 */
@Getter
public class AcceptRecoveryResponse {
    /** 접수만 하므로 언제나 참이다 */
    private final boolean accepted = true;
}
