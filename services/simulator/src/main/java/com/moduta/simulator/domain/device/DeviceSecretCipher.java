package com.moduta.simulator.domain.device;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** 가상 단말의 비밀값을 저장할 때 쓰는 암호화(D-SIM-37, ERD 3.1). 오류 문구에 키와 값을 넣지 않는다. */
public final class DeviceSecretCipher {

    /** 암호문에 함께 묶는 값의 종류. 다른 종류의 자리에 옮겨 넣은 암호문은 풀리지 않는다. */
    public enum SecretType {
        DEVICE_PRIVATE_KEY,
        EPHEMERAL_PRIVATE_KEY,
        /** 잠금 결과의 검증 자료로 옮긴 세션 키도 이 종류다(ERD 3.1). */
        SESSION_KEY,
        /** 저장하지 않는 값. 앱에 주는 후보 번호다(ERD 2장). */
        CANDIDATE
    }

    private static final Pattern KEY_ID = Pattern.compile("[a-z0-9]{1,20}");
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final String currentKeyId;
    private final Map<String, SecretKeySpec> keys;
    private final SecureRandom random = new SecureRandom();

    /**
     * 배포 비밀값으로 만든다.
     *
     * @param currentKeyId 새로 적재하는 단말에 쓸 비밀값의 이름
     * @param encodedKeys 이름별 비밀값(Base64, 32바이트)
     * @throws IllegalStateException 쓸 수 없는 설정일 때. 서비스가 뜨지 않게 한다
     */
    public DeviceSecretCipher(String currentKeyId, Map<String, String> encodedKeys) {
        Map<String, SecretKeySpec> decoded = new HashMap<>();
        encodedKeys.forEach((id, encoded) -> decoded.put(id, decode(id, encoded)));
        if (!decoded.containsKey(currentKeyId)) {
            throw new IllegalStateException("가상 단말 암호화 키가 없습니다: moduta.simulator.encryption.keys." + currentKeyId);
        }
        this.currentKeyId = currentKeyId;
        this.keys = Map.copyOf(decoded);
    }

    public String currentKeyId() {
        return currentKeyId;
    }

    /** nonce, 암호문, 인증 태그 순서로 이은 값을 돌려준다. */
    public byte[] encrypt(String keyId, SecretType type, String deviceId, byte[] secret) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            byte[] encrypted =
                    cipher(Cipher.ENCRYPT_MODE, keyId, type, deviceId, nonce).doFinal(secret);
            return ByteBuffer.allocate(NONCE_BYTES + encrypted.length)
                    .put(nonce)
                    .put(encrypted)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("가상 단말의 비밀값을 암호화하지 못했습니다", e);
        }
    }

    /**
     * 저장한 값을 푼다.
     *
     * @throws IllegalStateException 비밀값의 이름, 종류, 단말 번호가 다르거나 값이 바뀌었을 때
     */
    public byte[] decrypt(String keyId, SecretType type, String deviceId, byte[] encrypted) {
        try {
            ByteBuffer buffer = ByteBuffer.wrap(encrypted);
            byte[] nonce = new byte[NONCE_BYTES];
            buffer.get(nonce);
            byte[] body = new byte[buffer.remaining()];
            buffer.get(body);
            return cipher(Cipher.DECRYPT_MODE, keyId, type, deviceId, nonce).doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("가상 단말의 비밀값을 풀지 못했습니다", e);
        }
    }

    private Cipher cipher(int mode, String keyId, SecretType type, String deviceId, byte[] nonce)
            throws GeneralSecurityException {
        SecretKeySpec key = keys.get(keyId);
        if (key == null) {
            throw new IllegalStateException("가상 단말 암호화 키가 없습니다: moduta.simulator.encryption.keys." + keyId);
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(("MODUTA-SIM-V1|" + type + "|" + deviceId).getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    private static SecretKeySpec decode(String id, String encoded) {
        if (!KEY_ID.matcher(id).matches()) {
            throw new IllegalStateException("가상 단말 암호화 키의 이름은 소문자와 숫자 20자까지입니다: " + id);
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException e) {
            // 원인 문구에 값의 일부가 들어갈 수 있어 잇지 않는다
            throw new IllegalStateException("가상 단말 암호화 키가 Base64가 아닙니다: " + id);
        }
        if (key.length != KEY_BYTES) {
            throw new IllegalStateException("가상 단말 암호화 키가 32바이트가 아닙니다: " + id);
        }
        return new SecretKeySpec(key, "AES");
    }
}
