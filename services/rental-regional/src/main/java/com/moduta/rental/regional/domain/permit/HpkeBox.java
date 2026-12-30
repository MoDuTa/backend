package com.moduta.rental.regional.domain.permit;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.crypto.InvalidCipherTextException;
import org.bouncycastle.crypto.hpke.HPKE;
import org.bouncycastle.crypto.hpke.HPKEContextWithEncapsulation;
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters;
import org.jspecify.annotations.Nullable;

/**
 * 단말과 rental 사이의 암호화 규칙(API 명세서 1.3, D-RNT-170). HPKE(RFC 9180) 기본 방식이고 조합은 DHKEM(X25519), HKDF-SHA256, AES-256-GCM이다.
 *
 * <p>결과는 송신 임시 공개키 32바이트와 암호문을 이은 값이다.
 */
public final class HpkeBox {

    private static final byte[] SESSION_KEY_INFO = utf8("MODUTA-SESSION-KEY-V1");
    private static final byte[] SEALED_RECORDS_INFO = utf8("MODUTA-SEALED-RECORDS-V1");
    private static final int KEY_BYTES = 32;

    private HpkeBox() {}

    /**
     * 세션 키를 단말 임시 공개키로 암호화한다.
     *
     * @param deviceNonce 단말 응답에 적힌 문자열 그대로
     * @return 쓸 수 없는 임시 공개키(키 교환 결과가 모두 0)면 null
     */
    public static byte @Nullable [] sealSessionKey(
            byte[] ephemeralPublicKey, String bikeNo, String requestId, String deviceNonce, byte[] sessionKey) {
        byte[] aad = utf8(bikeNo + "\n" + requestId + "\n" + deviceNonce);
        return seal(ephemeralPublicKey, SESSION_KEY_INFO, aad, sessionKey);
    }

    /** 단말이 서버 봉인 공개키로 묶은 미전송 사건 묶음을 푼다. 이 개인키로 풀리지 않으면 null이다. */
    public static byte @Nullable [] openRecords(byte[] sealPrivateKey, String bikeNo, byte[] sealed) {
        return open(sealPrivateKey, SEALED_RECORDS_INFO, utf8(bikeNo), sealed);
    }

    static byte @Nullable [] seal(byte[] publicKey, byte[] info, byte[] aad, byte[] plain) {
        if (publicKey.length != KEY_BYTES) {
            return null;
        }
        HPKE hpke = hpke();
        try {
            HPKEContextWithEncapsulation context = hpke.setupBaseS(hpke.deserializePublicKey(publicKey), info);
            byte[] encapsulation = context.getEncapsulation();
            byte[] body = context.seal(aad, plain);
            return ByteBuffer.allocate(encapsulation.length + body.length)
                    .put(encapsulation)
                    .put(body)
                    .array();
        } catch (InvalidCipherTextException | RuntimeException e) {
            // 키 교환 결과가 모두 0인 공개키면 BouncyCastle이 실행 중 예외를 던진다
            return null;
        }
    }

    static byte @Nullable [] open(byte[] privateKey, byte[] info, byte[] aad, byte[] encrypted) {
        if (encrypted.length <= KEY_BYTES) {
            return null;
        }
        HPKE hpke = hpke();
        byte[] publicKey =
                new X25519PrivateKeyParameters(privateKey).generatePublicKey().getEncoded();
        AsymmetricCipherKeyPair keys = hpke.deserializePrivateKey(privateKey, publicKey);
        byte[] encapsulation = Arrays.copyOf(encrypted, KEY_BYTES);
        byte[] body = Arrays.copyOfRange(encrypted, KEY_BYTES, encrypted.length);
        try {
            return hpke.setupBaseR(encapsulation, keys, info).open(aad, body);
        } catch (InvalidCipherTextException | RuntimeException e) {
            return null;
        }
    }

    /** 상태가 있는 객체라 부를 때마다 새로 만든다. */
    private static HPKE hpke() {
        return new HPKE(HPKE.mode_base, HPKE.kem_X25519_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM256);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
