package com.moduta.statistics.domain.usage;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/**
 * R-STT-02, D-STT-07 전국 공통 고정 솔트 기반 단방향 해시 익명 키(HMAC-SHA-256, 32바이트) 생성기.
 *
 * <p>이용자 번호 원문을 저장하거나 로그에 남기지 않고 지자체·기간 간 중복 제거용 익명 키만 만든다.
 */
public final class AnonKeyHasher {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int REQUIRED_SALT_BYTES = 32;
    private static final String INVALID_SALT_MESSAGE =
            "익명 키 솔트(moduta.statistics.anon-key-salt)가 32바이트 Base64로 설정되지 않았습니다.";

    private final byte[] salt;

    public AnonKeyHasher(@Nullable String encodedSalt) {
        this.salt = decodeSalt(encodedSalt);
    }

    public byte[] hash(String userId) {
        if (userId.isBlank()) {
            throw new IllegalArgumentException("이용자 식별자가 비어 있습니다.");
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(salt, ALGORITHM));
            return mac.doFinal(userId.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("익명 키 해시 생성에 실패했습니다.", e);
        }
    }

    private static byte[] decodeSalt(@Nullable String encodedSalt) {
        if (encodedSalt == null || encodedSalt.isBlank()) {
            throw new IllegalStateException(INVALID_SALT_MESSAGE);
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(encodedSalt.trim());
            if (decoded.length != REQUIRED_SALT_BYTES) {
                throw new IllegalStateException(INVALID_SALT_MESSAGE);
            }
            return decoded;
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(INVALID_SALT_MESSAGE);
        }
    }
}
