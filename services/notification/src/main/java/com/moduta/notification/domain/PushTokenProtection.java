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
            byte[] raw = token.getBytes(UTF_8);
            String fingerprint = HexFormat.of().formatHex(fingerprint(search, raw));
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

    /** F-NTF-03 알림 저장 및 전송. 키 설정이 불완전하면 전달을 선점하지 않는다. */
    public void checkKeys() {
        try {
            if (MessageDigest.isEqual(key("cipher-key"), key("search-key")))
                throw errors.exception(CommonError.SERVICE_UNAVAILABLE);
        } catch (IllegalArgumentException invalid) {
            throw errors.exception(CommonError.SERVICE_UNAVAILABLE);
        }
    }

    /** F-NTF-03 알림 저장 및 전송. 기기와 최초 토큰 대조값이 모두 일치해야 한다. */
    public String reveal(String deviceId, String expectedKey, byte[] sealed) {
        try {
            byte[] encryption = key("cipher-key"), search = key("search-key");
            if (sealed.length <= 28 || MessageDigest.isEqual(encryption, search))
                throw errors.exception(CommonError.SERVICE_UNAVAILABLE);
            Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(
                    Cipher.DECRYPT_MODE,
                    new SecretKeySpec(encryption, "AES"),
                    new GCMParameterSpec(128, sealed, 0, 12));
            aes.updateAAD(deviceId.getBytes(UTF_8));
            byte[] raw = aes.doFinal(sealed, 12, sealed.length - 12);
            if (!MessageDigest.isEqual(HexFormat.of().parseHex(expectedKey), fingerprint(search, raw)))
                throw errors.exception(CommonError.SERVICE_UNAVAILABLE);
            return new String(raw, UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw errors.exception(CommonError.SERVICE_UNAVAILABLE);
        }
    }

    private byte[] fingerprint(byte[] search, byte[] raw) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(search, "HmacSHA256"));
        return mac.doFinal(raw);
    }

    private byte[] key(String name) {
        byte[] key = Base64.getDecoder().decode(env.getProperty("moduta.notification.push." + name, ""));
        if (key.length != 32) throw errors.exception(CommonError.SERVICE_UNAVAILABLE);
        return key;
    }
}
