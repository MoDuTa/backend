package com.moduta.simulator.domain.device;

import java.util.Base64;
import org.jspecify.annotations.Nullable;

/** 32바이트 키의 Base64 표기(44자). 단말 키, 서버 키, 자전거 자산의 단말 공개키가 모두 이 표기다. */
public final class KeyText {

    private static final int ENCODED_LENGTH = 44;
    private static final int KEY_LENGTH = 32;

    private KeyText() {}

    /** 32바이트 키가 아니면 null */
    public static byte @Nullable [] decode(String encoded) {
        if (encoded.length() != ENCODED_LENGTH) {
            return null;
        }
        try {
            byte[] key = Base64.getDecoder().decode(encoded);
            return key.length == KEY_LENGTH ? key : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
