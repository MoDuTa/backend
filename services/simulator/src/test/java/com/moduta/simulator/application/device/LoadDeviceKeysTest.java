package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.device.dto.LoadDeviceKeysResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.device.DeviceSecretCipher;
import com.moduta.simulator.domain.device.DeviceSecretCipher.SecretType;
import com.moduta.simulator.domain.device.KeyFileError;
import com.moduta.simulator.domain.device.KeyFileError.Reason;
import com.moduta.simulator.domain.device.KeyFileRejectedException;
import com.moduta.simulator.domain.device.TestKeys;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class LoadDeviceKeysTest {

    @Autowired
    DeviceFixture fixture;

    @Autowired
    DeviceSecretCipher cipher;

    @Test
    @DisplayName("F-SIM-01 기본 흐름 키마다 창고에 있는 가상 단말을 만들고 같은 공개키의 자전거에 연결한다")
    void loadsAndLinks() {
        TestKeys known = TestKeys.create();
        TestKeys unknown = TestKeys.create();
        fixture.changeBike("001-000123", 3, known);

        LoadDeviceKeysResult result = fixture.load(known, unknown);

        assertThat(result.getLoadedCount()).isEqualTo(2);
        assertThat(result.getLinkedCount()).isEqualTo(1);
        assertThat(result.getWaitingCount()).isEqualTo(1);
        String deviceId = fixture.deviceOf(known);
        assertThat(fixture.device(deviceId))
                .containsEntry("bike_no", "001-000123")
                .containsEntry("tenant_id", "001")
                .containsEntry("lock_state", "LOCKED")
                .containsEntry("boot_no", 1L);
        assertThat(fixture.location(deviceId)).containsEntry("location_type", "WAREHOUSE");
        assertThat(fixture.jdbc().sql("""
                                SELECT next_report_at BETWEEN linked_at AND linked_at + interval '10 minutes'
                                FROM virtual_device WHERE device_id = ?
                                """).param(deviceId).query(Boolean.class).single())
                .isTrue();
    }

    @Test
    @DisplayName("F-SIM-01 3단계 개인키는 배포 비밀값으로 암호화해 저장한다(R-SIM-02, D-SIM-37)")
    void encryptsPrivateKey() {
        TestKeys keys = TestKeys.create();

        fixture.load(keys);

        String deviceId = fixture.deviceOf(keys);
        Map<String, Object> device = fixture.device(deviceId);
        byte[] stored = (byte[]) device.get("private_key_enc");
        assertThat(device).containsEntry("enc_key_id", "v1");
        assertThat(stored).hasSize(60);
        assertThat(cipher.decrypt("v1", SecretType.DEVICE_PRIVATE_KEY, deviceId, stored))
                .isEqualTo(Base64.getDecoder().decode(keys.privateKey()));
    }

    @Test
    @DisplayName("F-SIM-01 5단계 적재한 수만 조작 기록에 남긴다")
    void recordsCounts() {
        fixture.load(TestKeys.create(), TestKeys.create());

        assertThat(fixture.actions("KEY_LOAD")).singleElement().satisfies(action -> {
            assertThat(action)
                    .containsEntry("operator_id", DeviceTestConfig.ROOT)
                    .containsEntry("target_type", "NONE")
                    .containsEntry("target_id", null);
            assertThat(action.get("detail")).isEqualTo("{\"linkedCount\": 0, \"loadedCount\": 2, \"waitingCount\": 2}");
        });
    }

    @Test
    @DisplayName("F-SIM-01 E1 틀린 행이 하나라도 있으면 아무것도 적재하지 않는다")
    void loadsNothingOnWrongRow() {
        TestKeys keys = TestKeys.create();
        TestKeys mismatched = new TestKeys(TestKeys.create().publicKey(), keys.privateKey());

        KeyFileRejectedException e =
                catchThrowableOfType(KeyFileRejectedException.class, () -> fixture.load(keys, mismatched));

        assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_KEY_FILE_INVALID);
        assertThat(e.getDetails()).containsExactly(new KeyFileError(3, Reason.KEY_PAIR_MISMATCH));
        assertThat(fixture.count("virtual_device")).isZero();
        assertThat(fixture.count("console_action")).isZero();
    }

    @Test
    @DisplayName("F-SIM-01 E2 이미 적재한 공개키가 있으면 그 행을 알리고 전체를 거절한다")
    void rejectsLoadedKey() {
        TestKeys loaded = TestKeys.create();
        fixture.load(loaded);

        KeyFileRejectedException e =
                catchThrowableOfType(KeyFileRejectedException.class, () -> fixture.load(TestKeys.create(), loaded));

        assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_KEY_DUPLICATED);
        assertThat(e.getDetails()).containsExactly(new KeyFileError(3, Reason.ALREADY_LOADED));
        assertThat(fixture.count("virtual_device")).isOne();
    }

    @Test
    @DisplayName("F-SIM-01 E3 연결 대기로 둔 가상 단말은 자전거 사본이 오면 연결된다")
    void linksWhenCopyArrives() {
        TestKeys keys = TestKeys.create();
        assertThat(fixture.load(keys).getWaitingCount()).isOne();

        fixture.changeBike("001-000123", 1, keys);

        assertThat(fixture.bikeOf(keys)).isEqualTo("001-000123");
    }

    @RepeatedTest(10)
    @DisplayName("F-SIM-01 E2 같은 파일이 동시에 두 번 와도 한 번만 적재하고 나머지는 겹침으로 거절한다")
    void loadsSameFileOnce() {
        TestKeys keys = TestKeys.create();

        var outcomes = ConcurrentCalls.twice(() -> fixture.load(keys));

        assertThat(outcomes.stream().map(ConcurrentCalls.Outcome::error).filter(Objects::nonNull))
                .singleElement()
                .isInstanceOfSatisfying(
                        KeyFileRejectedException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_KEY_DUPLICATED));
        assertThat(fixture.count("virtual_device")).isOne();
        assertThat(fixture.count("virtual_location")).isOne();
    }

    @RepeatedTest(20)
    @DisplayName("D-SIM-38 적재와 자전거 변경이 동시에 와도 연결이 빠지지 않는다")
    void linksWhenLoadAndChangeOverlap() {
        TestKeys keys = TestKeys.create();

        var outcomes = ConcurrentCalls.together(() -> fixture.load(keys).getLoadedCount(), () -> {
            fixture.changeBike("001-000123", 1, keys);
            return 1;
        });

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(fixture.bikeOf(keys)).isEqualTo("001-000123");
    }
}
