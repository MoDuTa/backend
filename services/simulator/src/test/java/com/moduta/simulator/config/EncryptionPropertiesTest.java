package com.moduta.simulator.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class EncryptionPropertiesTest {

    @Test
    @DisplayName("D-SIM-37 배포 환경 변수에서 이름별 키를 읽고, 문자열로 찍어도 키가 보이지 않는다")
    void bindsEnvironmentVariables() {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new SystemEnvironmentPropertySource(
                "systemEnvironment",
                Map.of(
                        "MODUTA_SIMULATOR_ENCRYPTION_CURRENTKEYID", "v2",
                        "MODUTA_SIMULATOR_ENCRYPTION_KEYS_V1", "first-key",
                        "MODUTA_SIMULATOR_ENCRYPTION_KEYS_V2", "second-key")));

        EncryptionProperties properties = new Binder(ConfigurationPropertySources.from(sources))
                .bind("moduta.simulator.encryption", Bindable.of(EncryptionProperties.class))
                .get();

        assertThat(properties.currentKeyId()).isEqualTo("v2");
        assertThat(properties.keys()).containsOnly(Map.entry("v1", "first-key"), Map.entry("v2", "second-key"));
        assertThat(properties.toString()).contains("v1", "v2").doesNotContain("first-key", "second-key");
    }
}
