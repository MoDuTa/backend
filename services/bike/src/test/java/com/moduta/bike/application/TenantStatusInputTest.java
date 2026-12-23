package com.moduta.bike.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.bike.domain.BikeError;
import com.moduta.common.core.error.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** F-BIK-01·10 원본 판정과 실제 적용값의 경계를 검증한다. */
class TenantStatusInputTest {
    private static final String ACTIVE = """
            {"tenantId":"001","operationStatus":"ACTIVE","appliedNo":3,"latestChangeNo":3,
             "appliedAt":"2026-12-23T08:00:00+09:00","checkedAt":"2026-12-23T10:00:00+09:00",
             "flags":{"isAssetRegistrationAllowed":true},"reservation":null,"terminationType":null,"endedAt":null}
            """;

    private final JsonMapper json = JsonMapper.builder().build();
    private final TenantStatusInput input =
            new TenantStatusInput(Clock.fixed(Instant.parse("2026-12-23T01:00:00Z"), ZoneOffset.UTC));

    @Test
    @DisplayName("F-BIK-01 E2 종료 예정 시각 전에는 활성 상태의 원본 허용 판정을 사용한다")
    void futureEndAllowsRegistration() {
        String data =
                ACTIVE.replace("\"latestChangeNo\":3", "\"latestChangeNo\":4").replace("\"reservation\":null", """
                        "reservation":{"reservationNo":4,"targetStatus":"ENDED",
                        "effectiveAt":"2026-12-23T10:00:01+09:00",
                        "flags":{"isAssetRegistrationAllowed":false}}
                        """);
        assertThat(input.source(json.readTree(data), "001").registrationAllowed())
                .isTrue();
    }

    @Test
    @DisplayName("F-BIK-01 E2 종료 예정 시각부터 원본이 등록을 막아도 현재 적용값은 활성으로 유지한다")
    void dueEndOnlyChangesRegistrationDecision() {
        String data = ACTIVE.replace("\"latestChangeNo\":3", "\"latestChangeNo\":4")
                .replace("\"isAssetRegistrationAllowed\":true", "\"isAssetRegistrationAllowed\":false")
                .replace("\"reservation\":null", """
                        "reservation":{"reservationNo":4,"targetStatus":"ENDED",
                        "effectiveAt":"2026-12-23T10:00:00+09:00",
                        "flags":{"isAssetRegistrationAllowed":false}}
                        """);
        var observed = input.source(json.readTree(data), "001");
        assertThat(observed.registrationAllowed()).isFalse();
        assertThat(observed.update().change().applied().status().name()).isEqualTo("ACTIVE");
        assertThat(observed.update().endedAt()).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"001\"|\"002\"",
                "\"appliedNo\":3|\"appliedNo\":3.5",
                "\"latestChangeNo\":3|\"latestChangeNo\":2",
                "\"isAssetRegistrationAllowed\":true|\"isAssetRegistrationAllowed\":\"true\"",
                "\"endedAt\":null|\"endedAt\":\"2026-12-23T10:00:00+09:00\""
            })
    @DisplayName("F-BIK-01 E3 타 지역이나 형식·판정이 맞지 않는 원본은 등록에 사용할 수 없다")
    void rejectsInvalidSourceValues(String replacement) {
        String[] pair = replacement.split("\\|", 2);
        String data = ACTIVE.replace(pair[0], pair[1]);
        assertThatThrownBy(() -> input.source(json.readTree(data), "001"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(BikeError.BIK_TENANT_UNAVAILABLE));
    }
}
