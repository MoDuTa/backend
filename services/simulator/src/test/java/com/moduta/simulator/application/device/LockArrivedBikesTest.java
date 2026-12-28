package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class LockArrivedBikesTest {

    @Autowired
    LockArrivedBikes lockArrivedBikes;

    @Autowired
    DeviceFixture devices;

    @Autowired
    MovableClock clock;

    @BeforeEach
    void start() {
        clock.moveTo(START.toZonedDateTime());
    }

    @Test
    @DisplayName("F-SIM-10 1단계 D-SIM-22 도착 시각이 된 자전거만 한 번 잠그고, 잠글 예정이 아닌 자전거는 두고 본다")
    void locksArrivedBikes() {
        String locking = moving("001-000001");
        String movingOnly = moving("001-000002");
        devices.jdbc()
                .sql("UPDATE virtual_location SET is_lock_on_arrival = false WHERE device_id = ?")
                .param(movingOnly)
                .update();
        clock.moveTo(START.plusMinutes(10).minusNanos(1_000).toZonedDateTime());
        lockArrivedBikes.execute();
        assertThat(devices.count("pending_event")).isZero();

        clock.moveTo(START.plusMinutes(10).toZonedDateTime());
        lockArrivedBikes.execute();
        lockArrivedBikes.execute();

        assertThat(devices.device(locking)).containsEntry("lock_state", "LOCKED");
        assertThat(devices.location(locking)).containsEntry("location_type", "STREET");
        assertThat(devices.device(movingOnly)).containsEntry("lock_state", "OPEN");
        assertThat(devices.location(movingOnly)).containsEntry("location_type", "MOVING");
        assertThat(devices.count("pending_event")).isOne();
    }

    @Test
    @DisplayName("F-SIM-10 1단계 F-SIM-03 E1 도착하기 전에 이미 잠겼으면 도착만 확정하고 잠금 결과를 만들지 않는다")
    void onlyArrivesWhenAlreadyLocked() {
        String deviceId = devices.linked("001-000001");
        devices.startMoving(deviceId);
        clock.moveTo(START.plusMinutes(10).toZonedDateTime());

        lockArrivedBikes.execute();

        assertThat(devices.location(deviceId))
                .containsEntry("location_type", "STREET")
                .containsEntry("is_lock_on_arrival", false);
        assertThat(devices.count("pending_event")).isZero();
    }

    @Test
    @DisplayName("F-SIM-10 1단계 한 대가 실패해도 나머지는 잠그고, 실패한 단말은 남겨 다음 주기에 다시 한다")
    void continuesAfterFailure(CapturedOutput output) {
        String broken = moving("001-000001");
        String healthy = moving("001-000002");
        // 개인키를 풀 수 없는 단말
        devices.jdbc()
                .sql("UPDATE virtual_device SET private_key_enc = set_byte(private_key_enc, 20,"
                        + " get_byte(private_key_enc, 20) # 1) WHERE device_id = ?")
                .param(broken)
                .update();
        devices.jdbc()
                .sql(
                        "UPDATE virtual_location SET move_arrive_at = move_arrive_at - interval '1 minute' WHERE device_id = ?")
                .param(broken)
                .update();
        clock.moveTo(START.plusMinutes(10).toZonedDateTime());

        lockArrivedBikes.execute();

        assertThat(devices.device(healthy)).containsEntry("lock_state", "LOCKED");
        assertThat(devices.device(broken)).containsEntry("lock_state", "OPEN");
        assertThat(devices.location(broken))
                .containsEntry("location_type", "MOVING")
                .containsEntry("is_lock_on_arrival", true);
        assertThat(output.getOut()).contains("도착한 가상 자전거를 잠그지 못했습니다").contains(broken);
    }

    private String moving(String bikeNo) {
        String deviceId = devices.linked(bikeNo);
        devices.open(deviceId);
        devices.startMoving(deviceId);
        return deviceId;
    }
}
