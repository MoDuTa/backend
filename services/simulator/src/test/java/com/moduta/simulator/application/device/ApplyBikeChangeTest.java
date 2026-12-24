package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.domain.device.TestKeys;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class ApplyBikeChangeTest {

    private static final String BIKE = "001-000001";
    private static final String OTHER_BIKE = "001-000002";

    private final TestKeys oldKeys = TestKeys.create();
    private final TestKeys newKeys = TestKeys.create();

    @Autowired
    DeviceFixture fixture;

    @Test
    @DisplayName("F-SIM-11 A1 단말을 바꾸면 새 단말에 연결하고, 이전 단말은 세션을 지워 창고에 둔다. 보내지 못한 사건은 남긴다")
    void movesLinkToNewDevice() {
        fixture.load(oldKeys, newKeys);
        fixture.changeBike(BIKE, 1, oldKeys);
        String oldDevice = fixture.deviceOf(oldKeys);
        fixture.jdbc()
                .sql(
                        "UPDATE virtual_location SET location_type = 'CENTER', latitude = 37, longitude = 127 WHERE device_id = ?")
                .param(oldDevice)
                .update();
        fixture.addSession(oldDevice, true);
        fixture.addPendingEvent(oldDevice);

        fixture.changeBike(BIKE, 2, newKeys);

        assertThat(fixture.bikeOf(newKeys)).isEqualTo(BIKE);
        assertThat(fixture.device(oldDevice))
                .containsEntry("bike_no", null)
                .containsEntry("tenant_id", null)
                .containsEntry("linked_at", null)
                .containsEntry("next_report_at", null)
                .containsEntry("next_event_send_at", null);
        assertThat(fixture.location(oldDevice))
                .containsEntry("location_type", "WAREHOUSE")
                .containsEntry("latitude", null);
        assertThat(fixture.count("device_session")).isZero();
        assertThat(fixture.count("pending_event")).isOne();
    }

    @Test
    @DisplayName("F-SIM-11 A1 보내지 못한 사건이 남은 단말을 다시 연결하면 사건을 다시 보내게 한다")
    void resumesPendingEvents() {
        fixture.load(oldKeys);
        fixture.changeBike(BIKE, 1, oldKeys);
        fixture.addPendingEvent(fixture.deviceOf(oldKeys));
        fixture.changeBike(BIKE, 2, null);

        fixture.changeBike(BIKE, 3, oldKeys);

        Map<String, Object> device = fixture.device(fixture.deviceOf(oldKeys));
        assertThat(device).containsEntry("bike_no", BIKE);
        assertThat(device.get("next_event_send_at")).isEqualTo(device.get("linked_at"));
    }

    @Test
    @DisplayName("D-SIM-19 공개키가 비어 오면 식별번호를 떼어 창고에 둔다")
    void unlinksWhenKeyIsCleared() {
        fixture.load(oldKeys);
        fixture.changeBike(BIKE, 1, oldKeys);

        fixture.changeBike(BIKE, 2, null);

        assertThat(fixture.bikeOf(oldKeys)).isNull();
        assertThat(fixture.jdbc()
                        .sql("SELECT count(*) FROM bike_copy WHERE key_fingerprint IS NULL AND bike_version = 2")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-SIM-11 E1 맞는 가상 단말이 없으면 사본만 남기고, 나중에 그 키를 적재하면 연결한다")
    void keepsCopyWithoutDevice() {
        fixture.changeBike(BIKE, 1, newKeys);
        assertThat(fixture.count("bike_copy")).isOne();

        assertThat(fixture.load(newKeys).getLinkedCount()).isOne();
    }

    @Test
    @DisplayName("F-SIM-11 E2 이미 반영한 버전이거나 더 낮은 버전이면 버린다")
    void ignoresOldVersion() {
        fixture.load(oldKeys, newKeys);
        fixture.changeBike(BIKE, 5, newKeys);

        fixture.changeBike(BIKE, 5, oldKeys);
        fixture.changeBike(BIKE, 4, null);

        assertThat(fixture.bikeOf(newKeys)).isEqualTo(BIKE);
        assertThat(fixture.bikeOf(oldKeys)).isNull();
    }

    @Test
    @DisplayName("F-SIM-11 2단계 공개키가 그대로인 변경은 놓인 자리와 세션을 건드리지 않는다")
    void keepsPlaceWhenKeyIsSame() {
        fixture.load(oldKeys);
        fixture.changeBike(BIKE, 1, oldKeys);
        String deviceId = fixture.deviceOf(oldKeys);
        fixture.startMoving(deviceId);
        fixture.addSession(deviceId, true);

        fixture.changeBike(BIKE, 2, oldKeys);

        assertThat(fixture.bikeOf(oldKeys)).isEqualTo(BIKE);
        assertThat(fixture.location(deviceId)).containsEntry("location_type", "MOVING");
        assertThat(fixture.count("device_session")).isOne();
    }

    @Test
    @DisplayName("D-SIM-38 단말이 다른 자전거로 옮겨 갈 때 두 자전거의 변경이 어느 순서로 와도 새 자전거에 연결된다")
    void movesDeviceBetweenBikesInAnyOrder() {
        fixture.load(oldKeys, newKeys);
        fixture.changeBike(BIKE, 1, oldKeys);
        fixture.changeBike(OTHER_BIKE, 1, newKeys);

        // 뗀 쪽이 먼저
        fixture.changeBike(BIKE, 2, null);
        fixture.changeBike(OTHER_BIKE, 2, oldKeys);
        assertThat(fixture.bikeOf(oldKeys)).isEqualTo(OTHER_BIKE);

        // 붙인 쪽이 먼저
        fixture.changeBike(BIKE, 3, oldKeys);
        fixture.changeBike(OTHER_BIKE, 3, null);
        assertThat(fixture.bikeOf(oldKeys)).isEqualTo(BIKE);
        assertThat(fixture.bikeOf(newKeys)).isNull();
    }

    @RepeatedTest(20)
    @DisplayName("D-SIM-38 단말을 떼는 변경과 다른 자전거에 붙이는 변경이 동시에 와도 새 자전거에 연결된다")
    void movesDeviceBetweenBikesTogether() {
        fixture.load(oldKeys);
        fixture.changeBike(BIKE, 1, oldKeys);

        var outcomes = ConcurrentCalls.together(() -> change(BIKE, 2, null), () -> change(OTHER_BIKE, 1, oldKeys));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(fixture.bikeOf(oldKeys)).isEqualTo(OTHER_BIKE);
    }

    @RepeatedTest(20)
    @DisplayName("F-SIM-11 E2 두 자전거의 단말을 서로 바꾼 변경이 동시에 와도 멈추지 않고 둘 다 맞게 연결된다")
    void swapsDevicesTogether() {
        fixture.load(oldKeys, newKeys);
        fixture.changeBike(BIKE, 1, oldKeys);
        fixture.changeBike(OTHER_BIKE, 1, newKeys);

        var outcomes = ConcurrentCalls.together(() -> change(BIKE, 2, newKeys), () -> change(OTHER_BIKE, 2, oldKeys));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(fixture.bikeOf(newKeys)).isEqualTo(BIKE);
        assertThat(fixture.bikeOf(oldKeys)).isEqualTo(OTHER_BIKE);
    }

    @RepeatedTest(20)
    @DisplayName("F-SIM-11 E2 같은 자전거의 두 버전이 동시에 와도 큰 버전의 단말에만 연결된다")
    void keepsLatestVersion() {
        fixture.load(oldKeys, newKeys);

        var outcomes = ConcurrentCalls.together(() -> change(BIKE, 1, oldKeys), () -> change(BIKE, 2, newKeys));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(fixture.bikeOf(newKeys)).isEqualTo(BIKE);
        assertThat(fixture.bikeOf(oldKeys)).isNull();
    }

    private int change(String bikeNo, long version, TestKeys keys) {
        fixture.changeBike(bikeNo, version, keys);
        return 1;
    }
}
