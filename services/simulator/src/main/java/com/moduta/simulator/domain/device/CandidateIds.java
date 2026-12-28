package com.moduta.simulator.domain.device;

import com.moduta.simulator.domain.device.DeviceSecretCipher.SecretType;
import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 앱에 주는 후보 번호(F-SIM-06, ERD 2장). 가상 단말 번호와 '가짜' 표시를 함께 암호화해, 앱이 번호로 진짜와 가짜를 가릴 수 없다. 저장하지 않는다.
 */
@RequiredArgsConstructor
public final class CandidateIds {

    /** 풀어 낸 후보 */
    public record Candidate(String deviceId, boolean isFake) {}

    private static final String PREFIX = "c_";
    private static final String CONTEXT = "candidate";
    private static final int UUID_BYTES = 16;
    private static final int PLAIN_BYTES = UUID_BYTES + 1;
    /** nonce 12바이트와 인증 태그 16바이트가 붙는다(ERD 3.1). */
    private static final int ENCRYPTED_BYTES = 12 + PLAIN_BYTES + 16;

    private final DeviceSecretCipher cipher;

    public String encode(String deviceId, boolean isFake) {
        UUID uuid = UUID.fromString(deviceId);
        byte[] plain = ByteBuffer.allocate(PLAIN_BYTES)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .put((byte) (isFake ? 1 : 0))
                .array();
        byte[] encrypted = cipher.encrypt(cipher.currentKeyId(), SecretType.CANDIDATE, CONTEXT, plain);
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(encrypted);
    }

    /** 우리가 준 번호가 아니면 null. 배포 비밀값을 바꾸기 전에 준 번호도 null이다. */
    public @Nullable Candidate decode(String candidateId) {
        if (!candidateId.startsWith(PREFIX)) {
            return null;
        }
        byte[] plain;
        try {
            byte[] encrypted = Base64.getUrlDecoder().decode(candidateId.substring(PREFIX.length()));
            if (encrypted.length != ENCRYPTED_BYTES) {
                return null;
            }
            plain = cipher.decrypt(cipher.currentKeyId(), SecretType.CANDIDATE, CONTEXT, encrypted);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(plain);
        return new Candidate(new UUID(buffer.getLong(), buffer.getLong()).toString(), buffer.get() == 1);
    }
}
