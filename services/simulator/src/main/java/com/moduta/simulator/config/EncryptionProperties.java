package com.moduta.simulator.config;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 가상 단말의 비밀값을 암호화하는 키(D-SIM-37). 값은 Vault에 두고 배포할 때 환경 변수로 받는다.
 *
 * @param currentKeyId 새로 적재하는 단말에 쓸 키의 이름
 * @param keys 이름별 키(Base64, 32바이트). 바꾼 뒤에도 옛 키로 암호화한 단말이 있는 동안은 옛 키를 함께 둔다
 */
@ConfigurationProperties("moduta.simulator.encryption")
public record EncryptionProperties(
        @DefaultValue("v1") String currentKeyId,
        @DefaultValue Map<String, String> keys) {

    /** 설정을 통째로 찍는 로그에 키가 남지 않게 한다. */
    @Override
    public String toString() {
        return "EncryptionProperties[currentKeyId=" + currentKeyId + ", keys=" + keys.keySet() + "]";
    }
}
