package com.moduta.rental.regional.domain.permit;

import java.util.Base64;

/** 배포 비밀값(Base64, 32바이트)을 읽는다. */
final class SecretKeys {

    private static final int KEY_BYTES = 32;

    private SecretKeys() {}

    /**
     * Base64를 풀고 길이를 확인한다.
     *
     * @param name 오류 문구에 쓸 이름. 값은 문구에 넣지 않는다
     * @throws IllegalStateException 값이 없거나 형식이 틀릴 때
     */
    static byte[] decode(String name, String encoded) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException e) {
            // 원인 문구에 값의 일부가 들어갈 수 있어 잇지 않는다
            throw new IllegalStateException(name + "가 Base64가 아닙니다");
        }
        if (key.length != KEY_BYTES) {
            throw new IllegalStateException(name + "가 없거나 32바이트가 아닙니다");
        }
        return key;
    }
}
