package com.moduta.rental.regional.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 단말과 주고받는 값에 쓰는 이 지자체의 키(D-RNT-172). 값은 Vault에 두고 배포할 때 환경 변수로 받는다. 키는 모두 Base64로 적은 32바이트다.
 *
 * @param serverKeyId 서버 서명 키 ID. {@code rnt-{지자체 번호}-sign-{yyyymm}-v{n}}
 * @param signingPrivateKey 서버 서명 개인키(Ed25519)
 * @param sealPrivateKeys 서버 봉인 개인키(X25519). 교체 중에는 새 키, 옛 키 순서로 둘을 적는다
 * @param sessionEncryptionKey 세션 키를 저장할 때 쓰는 키(AES-256)
 */
@ConfigurationProperties("moduta.rental.permit-keys")
public record PermitKeyProperties(
        @DefaultValue("") String serverKeyId,
        @DefaultValue("") String signingPrivateKey,
        @DefaultValue List<String> sealPrivateKeys,
        @DefaultValue("") String sessionEncryptionKey) {

    /** 설정을 통째로 찍는 로그에 키가 남지 않게 한다. */
    @Override
    public String toString() {
        return "PermitKeyProperties[serverKeyId=" + serverKeyId + "]";
    }
}
