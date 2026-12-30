package com.moduta.rental.regional.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 단말과 주고받는 값에 쓰는 이 지자체의 키(D-RNT-172). 값은 Vault에 두고 배포할 때 환경 변수로 받는다. 키는 모두 Base64로 적은 32바이트다. */
@ConfigurationProperties("moduta.rental")
public record PermitKeyProperties(
        @DefaultValue Signing signing,
        @DefaultValue Sealing sealing,
        @DefaultValue Session session) {

    /**
     * 허가 토큰과 허가값의 서버 서명(Ed25519).
     *
     * @param keyId {@code rnt-{지자체 번호}-sign-{yyyymm}-v{n}}. 비밀값이 아니다
     */
    public record Signing(
            @DefaultValue("") String keyId,
            @DefaultValue("") String privateKey) {

        @Override
        public String toString() {
            return "Signing[keyId=" + keyId + "]";
        }
    }

    /**
     * 봉인된 사건 기록을 여는 키(X25519).
     *
     * @param previousPrivateKey 키를 바꾸는 동안에만 두는 옛 키. 없으면 비어 있다
     */
    public record Sealing(
            @DefaultValue("") String privateKey,
            @DefaultValue("") String previousPrivateKey) {

        /** 여는 순서대로 새 키, 옛 키 */
        public List<String> privateKeys() {
            return previousPrivateKey.isBlank() ? List.of(privateKey) : List.of(privateKey, previousPrivateKey);
        }

        @Override
        public String toString() {
            return "Sealing[redacted]";
        }
    }

    /** DB에 두는 세션 키의 암호화(AES-256). */
    public record Session(@DefaultValue("") String encryptionKey) {

        @Override
        public String toString() {
            return "Session[redacted]";
        }
    }
}
