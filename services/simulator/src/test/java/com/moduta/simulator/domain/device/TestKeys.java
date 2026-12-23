package com.moduta.simulator.domain.device;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.EdECPrivateKey;
import java.util.Arrays;
import java.util.Base64;

/** 시험용 단말 키. 구현의 계산과 따로 JDK가 만든 진짜 짝이다. */
public record TestKeys(String publicKey, String privateKey) {

    public static TestKeys create() {
        try {
            KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            byte[] encoded = pair.getPublic().getEncoded();
            return new TestKeys(
                    Base64.getEncoder()
                            .encodeToString(Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length)),
                    Base64.getEncoder()
                            .encodeToString(((EdECPrivateKey) pair.getPrivate())
                                    .getBytes()
                                    .orElseThrow()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String line() {
        return publicKey + "," + privateKey;
    }

    public String fingerprint() {
        return KeyFingerprint.of(Base64.getDecoder().decode(publicKey));
    }

    /** 이 순서로 적은 단말 키 파일 */
    public static byte[] file(TestKeys... keys) {
        return ("publicKey,privateKey\n"
                        + String.join(
                                "\n", Arrays.stream(keys).map(TestKeys::line).toList()) + "\n")
                .getBytes(StandardCharsets.UTF_8);
    }
}
