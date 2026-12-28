package com.moduta.simulator.domain.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.domain.SimulatorErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 앱이 세션 키로 만든 요청 증명(D-SIM-27). 난수 16바이트와 HMAC-SHA-256 32바이트를 이은 값이다. */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class SessionProof {

    private static final int NONCE_BYTES = 16;
    private static final int TAG_BYTES = 32;

    private final byte[] nonce;
    private final byte[] tag;

    /**
     * 앱이 보낸 문자열을 푼다.
     *
     * @throws BusinessException Base64가 아니거나 48바이트가 아닐 때
     */
    public static SessionProof decode(String proof) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(proof);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        if (bytes.length != NONCE_BYTES + TAG_BYTES) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        return new SessionProof(
                Arrays.copyOf(bytes, NONCE_BYTES), Arrays.copyOfRange(bytes, NONCE_BYTES, bytes.length));
    }

    /** 이 세션 키로 이 요청 종류와 대여 번호에 만든 증명인지. 걸린 시간으로 태그를 짐작하지 못하게 비교한다. */
    public boolean isMadeWith(byte[] sessionKey, SessionRequestType type, String rentalId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(sessionKey, "HmacSHA256"));
            mac.update(("MODUTA-SESSION-V1\n" + type + "\n" + rentalId + "\n").getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(mac.doFinal(nonce), tag);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("요청 증명을 확인하지 못했습니다", e);
        }
    }

    boolean hasTag(byte[] stored) {
        return MessageDigest.isEqual(stored, tag);
    }
}
