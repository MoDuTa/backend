package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.device.dto.ReplaceServerKeysCommand;
import com.moduta.simulator.application.device.dto.ServerKeyResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.device.TestKeys;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class ReplaceServerKeysTest {

    private static final String KEY_1 = "PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw=";
    private static final String KEY_2 = "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=";
    private static final String SEAL = "hSDwCYkwp1R0i33ctD73Wg2/Og0mOBr066SpjqqbTmo=";
    private static final String V1 = "rnt-001-sign-202612-v1";
    private static final String V2 = "rnt-001-sign-202612-v2";

    @Autowired
    ReplaceServerKeys replaceServerKeys;

    @Autowired
    DeviceFixture fixture;

    @Test
    @DisplayName("F-SIM-01 A1 교체 중에는 옛 키와 새 키를 함께 두고, 새 키만 다시 넣으면 옛 키가 빠진다(D-SIM-24)")
    void replacesWholeSet() {
        replace("001", Map.of(V1, KEY_1), SEAL);

        ServerKeyResult both = replace("001", Map.of(V1, KEY_1, V2, KEY_2), SEAL);
        assertThat(both.getSignKeyIds()).containsExactly(V1, V2);
        assertThat(both.isHasSealKey()).isTrue();

        ServerKeyResult onlyNew = replace("001", Map.of(V2, KEY_1), KEY_2);
        assertThat(onlyNew.getSignKeyIds()).containsExactly(V2);
        assertThat(keys("001")).containsExactly("SEAL:" + KEY_2, V2 + ":" + KEY_1);
        assertThat(fixture.actions("COMMON_KEY_SET"))
                .hasSize(3)
                .last()
                .satisfies(action -> assertThat(action)
                        .containsEntry("target_type", "TENANT")
                        .containsEntry("target_id", "001")
                        .containsEntry("detail", "{\"signKeyIds\": [\"" + V2 + "\"]}"));
    }

    @Test
    @DisplayName("D-SIM-29 다른 지자체의 키는 바꾸지 않는다")
    void keepsOtherTenant() {
        replace("002", Map.of("rnt-002-sign-202612-v1", KEY_1), SEAL);

        replace("001", Map.of(V1, KEY_2), SEAL);

        assertThat(keys("002")).containsExactly("SEAL:" + SEAL, "rnt-002-sign-202612-v1:" + KEY_1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "rnt-002-sign-202612-v1",
                "rnt-001-sign-202613-v1",
                "rnt-001-sign-202612-v0",
                "rnt-001-seal-202612-v1",
                "RNT-001-sign-202612-v1",
                "rnt-001-sign-202612-v1 ",
                "rnt-001-sign-202612-v11111111111111111111"
            })
    @DisplayName("F-SIM-01 E4 형식이나 지자체 번호가 틀린 키 ID가 하나라도 있으면 저장된 키를 바꾸지 않는다")
    void rejectsWrongKeyId(String keyId) {
        replace("001", Map.of(V1, KEY_1), SEAL);

        assertRejected(Map.of(V2, KEY_2, keyId, KEY_2), SEAL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "c2hvcnQ=", "PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zg=="})
    @DisplayName("API-SIM-02 32바이트가 아닌 공개키가 있으면 저장된 키를 바꾸지 않는다")
    void rejectsWrongKey(String key) {
        replace("001", Map.of(V1, KEY_1), SEAL);

        assertRejected(Map.of(V2, key), SEAL);
        assertRejected(Map.of(V2, KEY_2), key);
    }

    @RepeatedTest(20)
    @DisplayName("F-SIM-01 A1 두 입력이 겹쳐도 두 목록이 섞이지 않고 나중 것만 남는다")
    void neverMixesTwoSets() {
        String other = TestKeys.create().publicKey();

        var outcomes = ConcurrentCalls.together(
                () -> replace("001", Map.of(V1, KEY_1), KEY_1), () -> replace("001", Map.of(V2, KEY_2), other));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(keys("001"))
                .isIn(List.of("SEAL:" + KEY_1, V1 + ":" + KEY_1), List.of("SEAL:" + other, V2 + ":" + KEY_2));
    }

    private void assertRejected(Map<String, String> signKeys, String sealKey) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> replace("001", signKeys, sealKey))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_INVALID_REQUEST));
        assertThat(keys("001")).containsExactly("SEAL:" + SEAL, V1 + ":" + KEY_1);
    }

    private ServerKeyResult replace(String tenantId, Map<String, String> signKeys, String sealKey) {
        return replaceServerKeys.execute(ReplaceServerKeysCommand.builder()
                .operatorId(DeviceTestConfig.ROOT)
                .tenantId(tenantId)
                .signKeys(signKeys)
                .sealPublicKey(sealKey)
                .build());
    }

    private List<String> keys(String tenantId) {
        return fixture.jdbc().sql("""
                SELECT key_id || ':' || encode(public_key, 'base64') FROM server_key
                WHERE tenant_id = ? ORDER BY key_use, key_id
                """).param(tenantId).query(String.class).list();
    }
}
