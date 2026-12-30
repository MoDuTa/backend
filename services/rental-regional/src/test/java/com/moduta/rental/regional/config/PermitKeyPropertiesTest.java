package com.moduta.rental.regional.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class PermitKeyPropertiesTest {

    @Test
    @DisplayName("D-RNT-172·174 배포 환경 변수에서 키를 읽고, 문자열로 찍어도 키가 보이지 않는다")
    void bindsEnvironmentVariables() {
        PermitKeyProperties keys = bind(Map.of(
                "MODUTA_RENTAL_SIGNING_KEY_ID", "rnt-001-sign-202701-v1",
                "MODUTA_RENTAL_SIGNING_PRIVATE_KEY", "signing-secret",
                "MODUTA_RENTAL_SEALING_PRIVATE_KEY", "sealing-secret",
                "MODUTA_RENTAL_SESSION_ENCRYPTION_KEY", "session-secret"));

        assertThat(keys.signing().keyId()).isEqualTo("rnt-001-sign-202701-v1");
        assertThat(keys.signing().privateKey()).isEqualTo("signing-secret");
        assertThat(keys.sealing().privateKeys()).containsExactly("sealing-secret");
        assertThat(keys.session().encryptionKey()).isEqualTo("session-secret");
        assertThat(keys.toString()).contains("rnt-001-sign-202701-v1").doesNotContain("secret");
        assertThat(keys.signing().toString() + keys.sealing() + keys.session()).doesNotContain("secret");
    }

    @Test
    @DisplayName("D-RNT-172 봉인 키를 바꾸는 동안에는 새 키와 옛 키를 함께 읽는다")
    void bindsPreviousSealingKey() {
        PermitKeyProperties keys = bind(Map.of(
                "MODUTA_RENTAL_SEALING_PRIVATE_KEY", "new-key",
                "MODUTA_RENTAL_SEALING_PREVIOUS_PRIVATE_KEY", "old-key"));

        assertThat(keys.sealing().privateKeys()).containsExactly("new-key", "old-key");
    }

    private static PermitKeyProperties bind(Map<String, Object> environment) {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new SystemEnvironmentPropertySource("systemEnvironment", environment));
        return new Binder(ConfigurationPropertySources.from(sources))
                .bind("moduta.rental", Bindable.of(PermitKeyProperties.class))
                .get();
    }
}
