package com.moduta.rental.regional.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 서버가 서명한 값(API 명세서 1.3) */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SignedTextResponse {

    private final String signedPayload;
    private final String signature;
}
