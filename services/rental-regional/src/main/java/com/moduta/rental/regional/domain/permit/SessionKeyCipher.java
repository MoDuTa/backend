package com.moduta.rental.regional.domain.permit;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 세션 키를 만들고, 해제 대기 동안 저장할 때 암호화한다(D-RNT-40·171). 다른 요청의 자리에 옮겨 넣은 암호문은 풀리지 않는다.
 *
 * <p>저장하는 값은 nonce, 암호문, 인증 태그 순서로 이은 것이다.
 */
public final class SessionKeyCipher {

    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    /**
     * 배포 비밀값으로 만든다.
     *
     * @throws IllegalStateException 키가 없거나 형식이 틀릴 때. 서비스가 뜨지 않게 한다
     */
    public SessionKeyCipher(String encodedKey) {
        this.key = new SecretKeySpec(SecretKeys.decode("세션 키 암호화 키", encodedKey), "AES");
    }

    /** 새 세션 키(32바이트) */
    public byte[] createSessionKey() {
        byte[] sessionKey = new byte[KEY_BYTES];
        random.nextBytes(sessionKey);
        return sessionKey;
    }

    public byte[] encrypt(String requestId, byte[] sessionKey) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, requestId, nonce).doFinal(sessionKey);
            return ByteBuffer.allocate(NONCE_BYTES + encrypted.length)
                    .put(nonce)
                    .put(encrypted)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("세션 키를 암호화하지 못했습니다", e);
        }
    }

    /**
     * 저장한 값을 푼다.
     *
     * @throws IllegalStateException 요청 번호나 암호화 키가 다르거나 값이 바뀌었을 때
     */
    public byte[] decrypt(String requestId, byte[] encrypted) {
        if (encrypted.length <= NONCE_BYTES) {
            throw new IllegalStateException("저장한 세션 키의 길이가 맞지 않습니다");
        }
        ByteBuffer buffer = ByteBuffer.wrap(encrypted);
        byte[] nonce = new byte[NONCE_BYTES];
        buffer.get(nonce);
        byte[] body = new byte[buffer.remaining()];
        buffer.get(body);
        try {
            return cipher(Cipher.DECRYPT_MODE, requestId, nonce).doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("저장한 세션 키를 풀지 못했습니다", e);
        }
    }

    private Cipher cipher(int mode, String requestId, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(("MODUTA-RNT-SESSION-V1|" + requestId).getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
