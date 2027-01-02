package com.moduta.rental.regional.domain.device;

import java.security.InvalidKeyException;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.Signature;
import java.security.SignatureException;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;

/** 단말 공개키(Ed25519 32바이트). 단말을 교체하면 사건 순번이 다시 시작하므로 사건을 자전거가 아니라 이 키로 묶는다. */
public final class DeviceKey {

    private static final String ALGORITHM = "Ed25519";
    private static final int LENGTH = 32;
    /** 32바이트 앞에 붙이면 X.509 형식이 된다(RFC 8410). */
    private static final byte[] X509_PREFIX = HexFormat.of().parseHex("302a300506032b6570032100");

    private final byte[] bytes;

    private DeviceKey(byte[] bytes) {
        this.bytes = bytes;
    }

    /**
     * 계약의 표기(Base64 44자)를 읽는다.
     *
     * @throws IllegalArgumentException 32바이트의 Base64가 아닐 때
     */
    public static DeviceKey of(String encoded) {
        byte[] bytes = Base64.getDecoder().decode(encoded);
        if (bytes.length != LENGTH) {
            throw new IllegalArgumentException("단말 공개키는 32바이트여야 합니다");
        }
        return new DeviceKey(bytes);
    }

    public byte[] bytes() {
        return bytes.clone();
    }

    /** 한 대여의 단말끼리 구분할 짧은 값. 키 앞 4바이트의 16진수 8자다(D-RNT-227). */
    public String shortId() {
        return HexFormat.of().formatHex(bytes, 0, 4);
    }

    /** 이 키의 단말이 서명했는지. 키나 서명의 형식이 틀려도 서명하지 않은 것으로 본다. */
    public boolean hasSigned(SignedValue value) {
        try {
            Signature verifier = Signature.getInstance(ALGORITHM);
            verifier.initVerify(KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(x509())));
            verifier.update(value.payload());
            return verifier.verify(value.signature());
        } catch (InvalidKeySpecException | InvalidKeyException | SignatureException e) {
            return false;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof DeviceKey key && Arrays.equals(bytes, key.bytes);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(bytes);
    }

    /** 계약의 표기(Base64 44자) */
    @Override
    public String toString() {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private byte[] x509() {
        byte[] encoded = Arrays.copyOf(X509_PREFIX, X509_PREFIX.length + LENGTH);
        System.arraycopy(bytes, 0, encoded, X509_PREFIX.length, LENGTH);
        return encoded;
    }
}
