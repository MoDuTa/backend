package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.DeviceTestConfig.ROOT;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.AnomalyTargetResult;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.SwitchAnomalyCommand;
import com.moduta.simulator.application.device.dto.SwitchAnomalyResult;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.domain.anomaly.AnomalyOutcome;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyTargetType;
import com.moduta.simulator.domain.anomaly.RequestedAnomaly;
import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import com.moduta.simulator.domain.device.DestinationType;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestKeys;
import com.moduta.simulator.domain.device.TestRental;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class SwitchAnomalyConcurrencyTest {

    @MockitoSpyBean
    AnomalySettingRepository anomalySettings;

    @Autowired
    SwitchAnomaly switchAnomaly;

    @Autowired
    OperateBike operateBike;

    @Autowired
    HeldRows rows;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void createDevice() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
        app.devices().changeStation("001-S1", 1, 10, "OPERATING", "001-B017");
    }

    @RepeatedTest(3)
    @DisplayName("F-SIM-04 E2 잠글 행이 없는 결제 시뮬레이터에 동시에 켜도 한 번만 켜지고 둘 다 같은 켠 시각을 답한다")
    void turnsOnPgOnce() {
        List<Outcome<AnomalyTargetResult>> outcomes =
                ConcurrentCalls.twice(() -> switchPg(RequestedAnomaly.ALL_NO_RESPONSE));

        assertThat(outcomes)
                .extracting(outcome -> outcome.value().getOutcome())
                .containsExactlyInAnyOrder(AnomalyOutcome.TURNED_ON, AnomalyOutcome.ALREADY_ON);
        assertThat(outcomes)
                .extracting(outcome ->
                        Objects.requireNonNull(outcome.value().getTurnedOnAt()).toInstant())
                .containsOnly(START.toInstant());
        assertThat(app.devices().actions("ANOMALY_ON")).hasSize(1);
    }

    @Test
    @DisplayName("F-SIM-04 E2 이미 켜진 것을 읽기 직전에 다른 요청이 껐으면 다시 켠다")
    void turnsOnAgainWhenTurnedOffBeforeReading() {
        app.devices().turnOn("PG", "PG", "ALL_NO_RESPONSE");
        AtomicBoolean isTurnedOff = new AtomicBoolean();
        doAnswer(call -> {
                    CompletableFuture.runAsync(() -> app.devices()
                                    .jdbc()
                                    .sql("DELETE FROM anomaly_setting")
                                    .update())
                            .get(10, TimeUnit.SECONDS);
                    isTurnedOff.set(true);
                    return Optional.empty();
                })
                .when(anomalySettings)
                .findById(any());
        clock.moveTo(START.plusSeconds(5).toZonedDateTime());

        AnomalyTargetResult result = switchPg(RequestedAnomaly.ALL_NO_RESPONSE);

        assertThat(isTurnedOff).isTrue();
        assertThat(result.getOutcome()).isEqualTo(AnomalyOutcome.TURNED_ON);
        assertThat(result.getTurnedOnAt()).isEqualTo(START.plusSeconds(5));
        assertThat(app.devices().count("anomaly_setting")).isOne();
    }

    @RepeatedTest(3)
    @DisplayName("F-SIM-04 4단계 두 요청이 LTE 끊김을 함께 꺼도 한 번만 끄고 조작 기록도 하나다")
    void turnsOffOnce() {
        switchDevice(RequestedAnomaly.LTE_DOWN, true);
        app.rent(RENTAL);

        List<Outcome<AnomalyTargetResult>> outcomes =
                ConcurrentCalls.twice(() -> switchDevice(RequestedAnomaly.LTE_DOWN, false));

        assertThat(outcomes)
                .extracting(outcome -> outcome.value().getOutcome())
                .containsExactlyInAnyOrder(AnomalyOutcome.TURNED_OFF, AnomalyOutcome.NOT_ON);
        assertThat(app.devices().actions("ANOMALY_OFF")).hasSize(1);
    }

    @RepeatedTest(3)
    @DisplayName("F-SIM-04 E3 무단 열림이 동시에 와도 한 번만 연다")
    void forcesOpenOnce() {
        assertThat(ConcurrentCalls.twice(() -> switchDevice(RequestedAnomaly.FORCE_OPEN, true)))
                .extracting(outcome -> outcome.value().getOutcome())
                .containsExactlyInAnyOrder(AnomalyOutcome.DONE, AnomalyOutcome.ALREADY_OPEN);
        assertThat(app.devices().actions("FORCE_OPEN")).hasSize(1);
    }

    @RepeatedTest(5)
    @DisplayName("F-SIM-04 A1 F-SIM-08 재부팅과 허가값이 겹치면, 먼저 연 해제는 기록이 남고 먼저 한 재부팅은 해제를 막는다")
    void rebootsWhileUnlocking() {
        SignedValue permit = TestRental.permit(app.respondToRent(RENTAL), RENTAL, 0);
        String candidate = app.candidate();

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> app.unlock().execute(candidate, permit).getResult(),
                () -> switchDevice(RequestedAnomaly.REBOOT, true).getOutcome());

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes.getLast().value()).isEqualTo(AnomalyOutcome.DONE);
        assertThat(app.devices().device(deviceId)).containsEntry("boot_no", 2L);
        if (outcomes.getFirst().value() == UnlockWithPermitResult.Outcome.OK) {
            assertThat(app.attempt(RENTAL)).containsEntry("status", "EXECUTED").containsEntry("boot_no", 1L);
            assertThat(app.session(deviceId)).containsEntry("rental_id", RENTAL).containsEntry("session_key_enc", null);
            assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        } else {
            assertThat(outcomes.getFirst().value()).isEqualTo(UnlockWithPermitResult.Outcome.REJECTED);
            assertThat(app.attempt(RENTAL)).containsEntry("status", "DISCARDED");
            assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "LOCKED");
            assertThat(app.pendingSeqs()).isEmpty();
        }
    }

    @Test
    @DisplayName("F-SIM-04 F-SIM-11 LTE 끊김을 끄려고 기다리는 사이 식별번호가 떨어졌으면 보낼 시각을 정하지 않는다")
    void turnsOffAfterUnlinked() throws Exception {
        switchDevice(RequestedAnomaly.LTE_DOWN, true);
        app.rent(RENTAL);

        Future<AnomalyTargetResult> turningOff = rows.whileHolding(
                "SELECT 1 FROM virtual_device FOR UPDATE",
                () -> switchDevice(RequestedAnomaly.LTE_DOWN, false),
                () -> app.devices().changeBike(BIKE, 2, null));

        assertThat(turningOff.get(10, TimeUnit.SECONDS).getOutcome()).isEqualTo(AnomalyOutcome.TURNED_OFF);
        assertThat(app.devices().device(deviceId))
                .containsEntry("bike_no", null)
                .containsEntry("next_event_send_at", null);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
    }

    @Test
    @DisplayName("F-SIM-04 5단계 연결 대기 단말을 기다리는 사이 자전거가 연결됐으면 조작 기록에 그 자전거를 남긴다")
    void recordsBikeLinkedWhileWaiting() throws Exception {
        TestKeys keys = TestKeys.create();
        app.devices().load(keys);
        String waiting = app.devices().deviceOf(keys);

        Future<SwitchAnomalyResult> rebooting = rows.whileHolding(
                "SELECT 1 FROM virtual_device WHERE device_id = '" + waiting + "' FOR UPDATE",
                () -> switchAnomaly.execute(
                        command(AnomalyTargetType.DEVICE, List.of(waiting), RequestedAnomaly.REBOOT, true)),
                () -> app.devices().changeBike("001-000124", 1, keys));

        assertThat(rebooting.get(10, TimeUnit.SECONDS).getResults()).hasSize(1);
        assertThat(app.devices().actions("REBOOT"))
                .singleElement()
                .satisfies(action -> assertThat(action).containsEntry("bike_no", "001-000124"));
    }

    @Test
    @DisplayName("API-SIM-06 도중에 실패하면 앞의 대상은 반영된 채로 남고, 같은 요청을 다시 보내면 나머지를 마친다")
    void keepsFinishedTargetsWhenLaterOneFails() {
        String other = app.devices().linked("001-000124");
        SwitchAnomalyCommand command =
                command(AnomalyTargetType.DEVICE, List.of(deviceId, other), RequestedAnomaly.LTE_DOWN, true);
        doThrow(new IllegalStateException("DB 오류"))
                .when(anomalySettings)
                .turnOnIfAbsent(argThat(id -> id != null && id.targetId().equals(other)), any(), any());

        assertThatIllegalStateException().isThrownBy(() -> switchAnomaly.execute(command));
        assertThat(app.devices().actions("ANOMALY_ON"))
                .extracting(action -> action.get("target_id"))
                .containsExactly(deviceId);

        reset(anomalySettings);
        assertThat(switchAnomaly.execute(command).getResults())
                .extracting(AnomalyTargetResult::getOutcome)
                .containsExactly(AnomalyOutcome.ALREADY_ON, AnomalyOutcome.TURNED_ON);
    }

    @Test
    @DisplayName("ERD 3.14 앞의 단말을 끝낸 뒤 다음 단말을 잠가, 여러 단말을 한꺼번에 잡고 기다리지 않는다")
    void doesNotHoldFinishedDevices() throws Exception {
        String other = app.devices().linked("001-000124");

        Future<SwitchAnomalyResult> rebooting = rows.whileHolding(
                "SELECT 1 FROM virtual_device WHERE device_id = '" + other + "' FOR UPDATE",
                () -> switchAnomaly.execute(
                        command(AnomalyTargetType.DEVICE, List.of(deviceId, other), RequestedAnomaly.REBOOT, true)),
                () -> {
                    // 앞의 단말은 이미 커밋해, 기다리지 않고 잡을 수 있다
                    rows.hold("SELECT 1 FROM virtual_device WHERE device_id = '" + deviceId + "' FOR UPDATE NOWAIT");
                    assertThat(app.devices().device(deviceId)).containsEntry("boot_no", 2L);
                });

        assertThat(rebooting.get(10, TimeUnit.SECONDS).getResults()).hasSize(2);
        assertThat(app.devices().device(other)).containsEntry("boot_no", 2L);
    }

    @Test
    @DisplayName("ERD 3.2 도착한 대여소를 단말보다 먼저 잡아, 놓기와 서로 기다리지 않는다")
    void locksArrivedStationFirst() throws Exception {
        app.rent(RENTAL);
        operateBike.execute(OperateBikeCommand.builder()
                .operatorId(ROOT)
                .bikeNo(BIKE)
                .operation(BikeOperation.MOVE_LOCK)
                .destination(new Destination(DestinationType.STATION, "001-S1", null, null))
                .travelSeconds(60)
                .build());
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());

        Future<AnomalyTargetResult> turningOn = rows.whileHolding(
                "SELECT 1 FROM station_copy WHERE station_id = '001-S1' FOR UPDATE",
                () -> switchDevice(RequestedAnomaly.GPS_NONE, true),
                () -> rows.hold("SELECT 1 FROM virtual_device FOR UPDATE"));

        assertThat(turningOn.get(10, TimeUnit.SECONDS).getOutcome()).isEqualTo(AnomalyOutcome.TURNED_ON);
        assertThat(app.devices().count("lock_result")).isOne();
    }

    @Test
    @DisplayName("F-SIM-04 2단계 D-SIM-41 도착한 자전거를 다른 처리가 잡고 있으면, 끝난 뒤 예약한 잠금을 하고 비콘을 끈다")
    void waitsForArrivedBikeBeforeTurningOffBeacon() throws Exception {
        app.devices().changeStation("001-S1", 1, 10, "OPERATING", "001-B017");
        app.rent(RENTAL);
        operateBike.execute(OperateBikeCommand.builder()
                .operatorId(ROOT)
                .bikeNo(BIKE)
                .operation(BikeOperation.MOVE_LOCK)
                .destination(new Destination(DestinationType.STATION, "001-S1", null, null))
                .travelSeconds(60)
                .build());
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());

        Future<SwitchAnomalyResult> turningOff = rows.whileHolding(
                "SELECT 1 FROM virtual_device WHERE device_id = '" + deviceId + "' FOR UPDATE",
                () -> switchAnomaly.execute(
                        command(AnomalyTargetType.BEACON, List.of("001-B017"), RequestedAnomaly.BEACON_OFF, true)),
                () -> assertThat(app.devices().count("anomaly_setting")).isZero());

        assertThat(turningOff.get(10, TimeUnit.SECONDS).getResults())
                .extracting(AnomalyTargetResult::getOutcome)
                .containsExactly(AnomalyOutcome.TURNED_ON);
        assertThat(app.devices().location(deviceId)).containsEntry("own_beacon_id", "001-B017");
    }

    private AnomalyTargetResult switchDevice(RequestedAnomaly anomaly, boolean isEnabled) {
        return switchAnomaly
                .execute(command(AnomalyTargetType.DEVICE, List.of(deviceId), anomaly, isEnabled))
                .getResults()
                .getFirst();
    }

    private AnomalyTargetResult switchPg(RequestedAnomaly anomaly) {
        return switchAnomaly
                .execute(command(AnomalyTargetType.PG, null, anomaly, true))
                .getResults()
                .getFirst();
    }

    private static SwitchAnomalyCommand command(
            AnomalyTargetType targetType,
            @Nullable List<String> targetIds,
            RequestedAnomaly anomaly,
            boolean isEnabled) {
        return SwitchAnomalyCommand.builder()
                .operatorId(ROOT)
                .targetType(targetType)
                .targetIds(targetIds)
                .anomalyType(anomaly)
                .isEnabled(isEnabled)
                .build();
    }
}
