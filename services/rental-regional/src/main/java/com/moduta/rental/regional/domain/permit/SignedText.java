package com.moduta.rental.regional.domain.permit;

/**
 * 서버가 서명한 값(API 명세서 1.3). 둘 다 Base64다.
 *
 * @param signedPayload 서명한 바이트 그대로
 */
public record SignedText(String signedPayload, String signature) {}
