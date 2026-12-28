package com.moduta.rental.regional.domain.device;

import java.util.Base64;

/** 단말이 서명한 값(API 명세서 1.3). 서명은 JSON을 다시 만들지 않고 푼 바이트 그대로 확인한다. */
public final class SignedValue {

    private final byte[] payload;
    private final byte[] signature;

    private SignedValue(byte[] payload, byte[] signature) {
        this.payload = payload;
        this.signature = signature;
    }

    /**
     * 서명 대상과 서명의 Base64를 푼다.
     *
     * @throws IllegalArgumentException Base64가 아닐 때
     */
    public static SignedValue of(String signedPayload, String signature) {
        return new SignedValue(
                Base64.getDecoder().decode(signedPayload), Base64.getDecoder().decode(signature));
    }

    public byte[] payload() {
        return payload.clone();
    }

    byte[] signature() {
        return signature.clone();
    }
}
