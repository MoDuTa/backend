package com.moduta.simulator.domain.device;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 공개키 지문. 자전거 사본과 가상 단말을 잇는 값이고 콘솔에 보이는 유일한 키 값이다(R-SIM-02). */
public final class KeyFingerprint {

    private KeyFingerprint() {}

    /** SHA-256 소문자 16진수 64자 */
    public static String of(byte[] publicKey) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(publicKey));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
