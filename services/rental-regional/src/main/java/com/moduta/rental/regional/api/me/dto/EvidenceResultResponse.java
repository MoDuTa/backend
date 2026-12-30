package com.moduta.rental.regional.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 증거 하나의 접수 결과 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class EvidenceResultResponse {

    private final String clientRef;
    private final String result;
}
