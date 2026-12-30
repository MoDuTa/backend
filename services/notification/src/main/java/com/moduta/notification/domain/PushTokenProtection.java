package com.moduta.notification.domain;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.moduta.common.core.error.*;
import java.nio.ByteBuffer;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** F-NTF-01 알림 수신 설정. 중복 검색키와 발송용 암호화 키는 두 pod가 같은 Vault 설정을 쓴다. */
@Component
@RequiredArgsConstructor
public class PushTokenProtection {
    private final Environment env;
    private final CommonErrorCodes errors;
    private final SecureRandom random = new SecureRandom();

    @RequiredArgsConstructor
    @lombok.Getter
    public static final class ProtectedToken {
        private final String key;
        private final byte[] cipher;
    }

    public ProtectedToken protect(String deviceId, String token) {
        try {
            byte[] encryption = key("cipher-key"), search = key("search-key");
            if (MessageDigest.isEqual(encryption, search)) throw errors.exception(CommonError.SERVICE_UNAVAILABLE);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(search, "HmacSHA256"));
            byte[] raw = token.getBytes(UTF_8);
            String fingerprint = HexFormat.of().formatHex(mac.doFinal(raw));
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(encryption, "AES"), new GCMParameterSpec(128, nonce));
            aes.updateAAD(deviceId.getBytes(UTF_8));
            byte[] sealed = aes.doFinal(raw);
            return new ProtectedToken(
                    fingerprint,
                    ByteBuffer.allocate(nonce.length + sealed.length)
                            .put(nonce)
                            .put(sealed)
                            .array());
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw errors.exception(CommonError.SERVICE_UNAVAILABLE);
        }
    }

    private byte[] key(String name) {
        byte[] key = Base64.getDecoder().decode(env.getProperty("moduta.notification.push." + name, ""));
        if (key.length != 32) throw errors.exception(CommonError.SERVICE_UNAVAILABLE);
        return key;
    }
}
