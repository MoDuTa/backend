package com.moduta.rental.regional.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.LocalTime;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class CopyReconcilePropertiesTest {

    private static final String VARIABLE = "MODUTA_RENTAL_COPYRECONCILE_STARTTIME";

    @Test
    @DisplayName("F-RNT-26 3단계 대조는 설정이 없으면 02시에, 있으면 배포 환경 변수의 시각에 시작한다")
    void readsStartTime() {
        assertThat(bind(Map.of()).startTime()).isEqualTo(LocalTime.of(2, 0));
        assertThat(bind(Map.of(VARIABLE, "10:30")).startTime()).isEqualTo(LocalTime.of(10, 30));
        assertThatExceptionOfType(BindException.class).isThrownBy(() -> bind(Map.of(VARIABLE, "0 0 2 * * *")));
    }

    private static CopyReconcileProperties bind(Map<String, Object> environment) {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new SystemEnvironmentPropertySource("systemEnvironment", environment));
        return new Binder(ConfigurationPropertySources.from(sources))
                .bindOrCreate("moduta.rental.copy-reconcile", CopyReconcileProperties.class);
    }
}
