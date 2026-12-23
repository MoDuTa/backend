package com.moduta.simulator.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

class PgPropertiesTest {

    @Test
    @DisplayName("D-SIM-35 설정이 없으면 payment의 응답 대기 10초보다 긴 15초를 기다리고, 늦은 승인은 5분 뒤 보인다")
    void usesSpecifiedDefaults() {
        PgProperties properties =
                Binder.get(new MockEnvironment()).bindOrCreate("moduta.simulator.pg", PgProperties.class);

        assertThat(properties.noResponseHold()).isEqualTo(Duration.ofSeconds(15));
        assertThat(properties.lateApprovalDelay()).isEqualTo(Duration.ofMinutes(5));
    }
}
