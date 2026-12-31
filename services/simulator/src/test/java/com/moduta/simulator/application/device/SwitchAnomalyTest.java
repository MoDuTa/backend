package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.NEXT_RENTAL;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.AppFixture.proof;
import static com.moduta.simulator.application.device.DeviceTestConfig.ROOT;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static com.moduta.simulator.domain.device.SessionRequestType.LOCK_RESULT;
import static com.moduta.simulator.domain.device.SessionRequestType.TEMP_UNLOCK;
import static com.moduta.simulator.domain.device.TestRental.SESSION_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.ActiveAnomalyResult;
import com.moduta.simulator.application.device.dto.AnomalyTargetResult;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.RespondToPermitTokenResult;
import com.moduta.simulator.application.device.dto.SwitchAnomalyCommand;
import com.moduta.simulator.application.device.dto.SwitchAnomalyResult;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.anomaly.AnomalyOutcome;
import com.moduta.simulator.domain.anomaly.AnomalyTargetType;
import com.moduta.simulator.domain.anomaly.RequestedAnomaly;
import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import com.moduta.simulator.domain.device.DestinationType;
import com.moduta.simulator.domain.device.DueReport;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
@RecordApplicationEvents
class SwitchAnomalyTest {

    private static final String OTHER_BIKE = "001-000124";
    private static final String STATION = "001-S1";
    private static final String BEACON = "001-B017";
    private static final OffsetDateTime LATER = START.plusMinutes(3);

    @MockitoBean
    DeviceMessagePort rental;

    @Autowired
    SwitchAnomaly switchAnomaly;

    @Autowired
    OperateBike operateBike;

    @Autowired
    SendEvents sendEvents;

    @Autowired
    SendStatusReport sendStatusReport;

    @Autowired
    ApplicationEvents events;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void createDevice() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
        app.devices().changeStation(STATION, 1, 10, "OPERATING", BEACON);
    }

    @Test
    @DisplayName("F-SIM-04 기본 흐름 여러 단말에 켜고, 대상마다 결과와 조작 기록을 남기며, 켜진 재현 전체를 답한다")
    void turnsOnDevices() {
        String other = app.devices().linked(OTHER_BIKE);
        app.devices().turnOn("DEVICE", deviceId, "GPS_NONE");
        clock.moveTo(LATER.toZonedDateTime());

        SwitchAnomalyResult result =
                on(AnomalyTargetType.DEVICE, List.of(deviceId, other, deviceId), RequestedAnomaly.BLE_NO_RESPONSE);

        assertThat(result.getResults())
                .extracting(
                        AnomalyTargetResult::getTargetId,
                        AnomalyTargetResult::getOutcome,
                        target -> target.getTurnedOnAt().toInstant())
                .containsExactly(
                        tuple(deviceId, AnomalyOutcome.TURNED_ON, LATER.toInstant()),
                        tuple(other, AnomalyOutcome.TURNED_ON, LATER.toInstant()));
        assertThat(result.getActiveAnomalies())
                .extracting(
                        ActiveAnomalyResult::getTargetType,
                        ActiveAnomalyResult::getTargetId,
                        ActiveAnomalyResult::getAnomalyType)
                .containsExactlyInAnyOrder(
                        tuple("DEVICE", deviceId, "GPS_NONE"),
                        tuple("DEVICE", deviceId, "BLE_NO_RESPONSE"),
                        tuple("DEVICE", other, "BLE_NO_RESPONSE"));
        assertThat(app.sendToken("RENT", RENTAL, 1).getResult())
                .as("다음 동작부터 적용한다")
                .isEqualTo(RespondToPermitTokenResult.Outcome.NO_RESPONSE);
        assertThat(app.devices().actions("ANOMALY_ON"))
                .extracting(
                        action -> action.get("operator_id"),
                        action -> action.get("target_type"),
                        action -> action.get("target_id"),
                        action -> action.get("bike_no"),
                        action -> action.get("detail"))
                .containsExactly(
                        tuple(ROOT, "DEVICE", deviceId, BIKE, "{\"anomalyType\": \"BLE_NO_RESPONSE\"}"),
                        tuple(ROOT, "DEVICE", other, OTHER_BIKE, "{\"anomalyType\": \"BLE_NO_RESPONSE\"}"));
        assertThat(app.devices()
                        .jdbc()
                        .sql("SELECT DISTINCT turned_on_by FROM anomaly_setting WHERE anomaly_type = 'BLE_NO_RESPONSE'")
                        .query(String.class)
                        .single())
                .isEqualTo(ROOT);
    }

    @ParameterizedTest
    @CsvSource({"BEACON,BEACON_OFF,001-B017", "PG,ALL_NO_RESPONSE,"})
    @DisplayName("F-SIM-04 기본 흐름 가상 비콘과 결제 시뮬레이터도 켜고 끈다")
    void switchesBeaconAndPg(AnomalyTargetType targetType, RequestedAnomaly anomaly, @Nullable String targetId) {
        List<String> targetIds = targetId == null ? null : List.of(targetId);
        String answeredId = targetId == null ? "PG" : targetId;

        SwitchAnomalyResult on = on(targetType, targetIds, anomaly);
        SwitchAnomalyResult off = off(targetType, targetIds, anomaly);

        assertThat(on.getResults())
                .extracting(AnomalyTargetResult::getTargetId, AnomalyTargetResult::getOutcome)
                .containsExactly(tuple(answeredId, AnomalyOutcome.TURNED_ON));
        assertThat(on.getActiveAnomalies())
                .extracting(ActiveAnomalyResult::getTargetId, ActiveAnomalyResult::getAnomalyType)
                .containsExactly(tuple(answeredId, anomaly.name()));
        assertThat(off.getResults())
                .extracting(AnomalyTargetResult::getTargetId, AnomalyTargetResult::getOutcome)
                .containsExactly(tuple(answeredId, AnomalyOutcome.TURNED_OFF));
        assertThat(off.getResults().getFirst().getTurnedOnAt()).isNull();
        assertThat(off.getActiveAnomalies()).isEmpty();
        for (String actionType : List.of("ANOMALY_ON", "ANOMALY_OFF")) {
            assertThat(app.devices().actions(actionType))
                    .singleElement()
                    .satisfies(action -> assertThat(action)
                            .containsEntry("target_type", targetType.name())
                            .containsEntry("target_id", targetId)
                            .containsEntry("bike_no", null));
        }
    }

    @Test
    @DisplayName("F-SIM-04 E2 이미 켜져 있으면 처음 켠 시각을 답하고, 켜져 있지 않은 것을 끄면 바꾸지 않으며, 둘 다 조작 기록을 남기지 않는다")
    void leavesUnchangedSetting() {
        app.devices().turnOn("DEVICE", deviceId, "GPS_NONE");
        clock.moveTo(LATER.toZonedDateTime());

        AnomalyTargetResult again = onDevice(RequestedAnomaly.GPS_NONE);
        AnomalyTargetResult notOn = off(AnomalyTargetType.DEVICE, List.of(deviceId), RequestedAnomaly.GPS_OFFSET)
                .getResults()
                .getFirst();

        assertThat(again.getOutcome()).isEqualTo(AnomalyOutcome.ALREADY_ON);
        assertThat(again.getTurnedOnAt()).isEqualTo(START);
        assertThat(notOn.getOutcome()).isEqualTo(AnomalyOutcome.NOT_ON);
        assertThat(app.devices().count("anomaly_setting")).isOne();
        assertThat(app.devices().count("console_action")).isEqualTo(setupActions());
    }

    @Test
    @DisplayName("F-SIM-04 4단계 LTE 끊김을 끄면 쌓인 사건을 보낼 시각을 지금으로 당기고 커밋한 뒤 바로 보내게 한다")
    void sendsPendingAfterLteIsBack() {
        onDevice(RequestedAnomaly.LTE_DOWN);
        app.rent(RENTAL);
        events.clear();
        OffsetDateTime turnedOffAt = START.plusSeconds(10);
        clock.moveTo(turnedOffAt.toZonedDateTime());

        assertThat(offDevice(RequestedAnomaly.LTE_DOWN).getOutcome()).isEqualTo(AnomalyOutcome.TURNED_OFF);

        assertThat(nextSendAt()).isEqualTo(turnedOffAt);
        assertThat(events.stream(SendEvents.Requested.class)).containsExactly(new SendEvents.Requested(deviceId));
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(2L);
        assertThat(sendEvents.execute(deviceId)).isNull();
        assertThat(app.pendingSeqs()).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-04 4단계 쌓인 사건이 없거나, LTE 끊김이 아니거나, 이미 꺼져 있으면 보낼 시각을 당기지 않는다")
    void doesNotPullSendTime() {
        onDevice(RequestedAnomaly.LTE_DOWN);
        offDevice(RequestedAnomaly.LTE_DOWN);
        assertThat(app.devices().device(deviceId).get("next_event_send_at")).isNull();

        app.rent(RENTAL);
        OffsetDateTime resendAt = nextSendAt();
        events.clear();
        clock.moveTo(START.plusSeconds(10).toZonedDateTime());
        onDevice(RequestedAnomaly.GPS_NONE);
        offDevice(RequestedAnomaly.GPS_NONE);
        offDevice(RequestedAnomaly.LTE_DOWN);

        assertThat(nextSendAt()).isEqualTo(resendAt);
        assertThat(events.stream(SendEvents.Requested.class)).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-04 A1 무단 열림은 잠금만 열고 대여와 사건을 만들지 않으며, 다음 상태 보고에 열림으로 담긴다")
    void forcesOpen() {
        SwitchAnomalyResult result = on(AnomalyTargetType.DEVICE, List.of(deviceId), RequestedAnomaly.FORCE_OPEN);

        assertThat(result.getResults().getFirst().getOutcome()).isEqualTo(AnomalyOutcome.DONE);
        assertThat(result.getResults().getFirst().getTurnedOnAt()).isNull();
        assertThat(result.getActiveAnomalies()).isEmpty();
        assertThat(app.devices().device(deviceId))
                .containsEntry("lock_state", "OPEN")
                .containsEntry("last_event_seq", 0L)
                .containsEntry("next_event_send_at", null);
        for (String table : List.of("anomaly_setting", "device_session", "pending_event")) {
            assertThat(app.devices().count(table)).as(table).isZero();
        }
        assertThat(app.devices().actions("FORCE_OPEN"))
                .singleElement()
                .satisfies(action ->
                        assertThat(action).containsEntry("target_id", deviceId).containsEntry("bike_no", BIKE));

        assertThat(sendStatusReport.execute(new DueReport(deviceId, BIKE))).isNull();
        ArgumentCaptor<SignedValue> message = ArgumentCaptor.captor();
        verify(rental).sendStatusReport(any(), any(), message.capture(), any());
        assertThat(TestRental.json(message.getValue()).get("lockState").asString())
                .isEqualTo("OPEN");
    }

    @Test
    @DisplayName("F-SIM-04 E3 이미 열려 있으면 무단 열림을 하지 않고 조작 기록도 남기지 않는다")
    void doesNotForceOpenTwice() {
        app.rent(RENTAL);

        assertThat(onDevice(RequestedAnomaly.FORCE_OPEN).getOutcome()).isEqualTo(AnomalyOutcome.ALREADY_OPEN);

        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "OPEN");
        assertThat(app.devices().actions("FORCE_OPEN")).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-04 A1 D-SIM-31 재부팅은 세션 키와 쓰지 않은 난수·임시 키만 버리고, 대여 번호·해제 기록·미전송 사건을 남긴다")
    void reboots() {
        app.rent(RENTAL);
        SignedValue unusedPermit = TestRental.permit(app.respondToRent(NEXT_RENTAL), NEXT_RENTAL, 0);
        Map<String, Object> executed = app.attempt(RENTAL);
        clock.moveTo(START.plusSeconds(5).toZonedDateTime());

        SwitchAnomalyResult result = on(AnomalyTargetType.DEVICE, List.of(deviceId), RequestedAnomaly.REBOOT);

        assertThat(result.getResults().getFirst().getOutcome()).isEqualTo(AnomalyOutcome.DONE);
        assertThat(result.getActiveAnomalies()).isEmpty();
        assertThat(app.devices().device(deviceId))
                .containsEntry("boot_no", 2L)
                .containsEntry("lock_state", "OPEN")
                .containsEntry("last_event_seq", 2L);
        assertThat(app.devices()
                        .jdbc()
                        .sql("SELECT booted_at FROM virtual_device")
                        .query(OffsetDateTime.class)
                        .single())
                .isEqualTo(START.plusSeconds(5));
        assertThat(app.session(deviceId)).containsEntry("rental_id", RENTAL).containsEntry("session_key_enc", null);
        assertThat(app.attempt(NEXT_RENTAL))
                .containsEntry("status", "DISCARDED")
                .containsEntry("nonce", null)
                .containsEntry("ephemeral_private_key_enc", null);
        assertThat(app.attempt(RENTAL)).usingRecursiveComparison().isEqualTo(executed);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        assertThat(app.devices().count("anomaly_setting")).isZero();
        assertThat(app.devices().actions("REBOOT")).hasSize(1);

        assertThat(app.sendPermit(unusedPermit).getResult())
                .as("재부팅 전의 난수로는 열지 않는다")
                .isEqualTo(UnlockWithPermitResult.Outcome.REJECTED);
        assertThat(app.request(TEMP_UNLOCK, RENTAL, proof(SESSION_KEY, TEMP_UNLOCK, RENTAL, 1))
                        .getResult())
                .as("앱은 예비 경로로 간다(F-SIM-09 E1)")
                .isEqualTo(HandleSessionRequestResult.Outcome.NO_SESSION);
    }

    @Test
    @DisplayName("F-SIM-04 A1 재부팅한 뒤 잠가도 잠금 결과에 그 대여 번호와 새 부팅 번호를 담는다")
    void keepsRentalAfterReboot() {
        app.rent(RENTAL);
        onDevice(RequestedAnomaly.REBOOT);

        operate(BikeOperation.LOCK, null, null);

        JsonNode lockResult = TestRental.json(app.pendingEvents().getLast());
        assertThat(lockResult.get("rentalId").asString()).isEqualTo(RENTAL);
        assertThat(lockResult.get("bootNo").asLong()).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    @DisplayName("F-SIM-04 A1 D-SIM-44 잠근 뒤 재부팅해도, 잠글 때 세션을 버렸든 남겼든 그 세션 키로 마지막 잠금 결과를 받는다")
    void givesLockResultAfterReboot(boolean isSessionDiscarded) {
        app.rent(RENTAL);
        if (isSessionDiscarded) {
            operate(BikeOperation.MOVE_LOCK, new Destination(DestinationType.STATION, STATION, null, null), null);
        } else {
            operate(BikeOperation.LOCK, null, null);
        }
        assertThat(app.devices().count("device_session")).isEqualTo(isSessionDiscarded ? 0 : 1);

        onDevice(RequestedAnomaly.REBOOT);

        HandleSessionRequestResult lockResult =
                app.request(LOCK_RESULT, RENTAL, proof(SESSION_KEY, LOCK_RESULT, RENTAL, 1));
        assertThat(lockResult.getResult()).isEqualTo(HandleSessionRequestResult.Outcome.OK);
        assertThat(lockResult.getEvidence().encodedSignature())
                .isEqualTo(app.pendingEvents().getLast().encodedSignature());
        assertThat(app.request(TEMP_UNLOCK, RENTAL, proof(SESSION_KEY, TEMP_UNLOCK, RENTAL, 2))
                        .getResult())
                .as("그 키로 잠금을 풀지는 못한다")
                .isEqualTo(HandleSessionRequestResult.Outcome.NO_SESSION);
    }

    @Test
    @DisplayName("F-SIM-04 D-SIM-41 도착했으면 예약한 잠금을 바꾸기 전의 재현으로 먼저 하고, 켠 재현은 그다음 동작부터 적용한다")
    void locksArrivedBikeFirst() {
        app.rent(RENTAL);
        operate(BikeOperation.MOVE_LOCK, new Destination(DestinationType.STATION, STATION, null, null), 60);
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());

        onDevice(RequestedAnomaly.LEVER_HALF_LOCKED);

        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "LOCKED");
        assertThat(app.devices().location(deviceId)).containsEntry("location_type", "STATION");
        assertThat(isFullyLocked()).isTrue();

        assertThat(onDevice(RequestedAnomaly.FORCE_OPEN).getOutcome()).isEqualTo(AnomalyOutcome.DONE);
        operate(BikeOperation.LOCK, null, null);
        assertThat(isFullyLocked()).isFalse();
    }

    @Test
    @DisplayName("F-SIM-04 D-SIM-41 예약한 잠금을 하지 않은 채 도착한 자전거의 무단 열림은 잠금 결과를 남긴 뒤에 연다")
    void forcesOpenAfterReservedLock() {
        app.rent(RENTAL);
        operate(BikeOperation.MOVE_LOCK, new Destination(DestinationType.STATION, STATION, null, null), 60);
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());

        assertThat(onDevice(RequestedAnomaly.FORCE_OPEN).getOutcome()).isEqualTo(AnomalyOutcome.DONE);

        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "OPEN");
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L, 3L);
        assertThat(isFullyLocked()).isTrue();
        assertThat(app.devices().count("device_session")).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-SIM-04 2단계 D-SIM-41 비콘을 켜고 끌 때도 도착한 자전거의 예약한 잠금을 바꾸기 전의 비콘으로 먼저 한다")
    void locksArrivedBikeBeforeSwitchingBeacon(boolean isTurningOff) {
        if (!isTurningOff) {
            on(AnomalyTargetType.BEACON, List.of(BEACON), RequestedAnomaly.BEACON_OFF);
        }
        app.rent(RENTAL);
        operate(BikeOperation.MOVE_LOCK, new Destination(DestinationType.STATION, STATION, null, null), 60);
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());

        switchAnomaly.execute(
                command(AnomalyTargetType.BEACON, List.of(BEACON), RequestedAnomaly.BEACON_OFF, isTurningOff));

        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "LOCKED");
        assertThat(app.devices().location(deviceId))
                .containsEntry("location_type", "STATION")
                .containsEntry("own_beacon_id", isTurningOff ? BEACON : null);
        // 같은 지자체의 비콘을 인식한 잠금만 세션을 버린다(F-SIM-03 5단계)
        assertThat(app.devices().count("device_session")).isEqualTo(isTurningOff ? 0 : 1);
    }

    @Test
    @DisplayName("F-SIM-04 2단계 비콘을 꺼도 아직 도착하지 않았거나 다른 대여소에 도착한 자전거는 잠그지 않는다")
    void leavesOtherReservedLocksWhenSwitchingBeacon() {
        app.devices().changeStation("001-S2", 1, 10, "OPERATING", "001-B018");
        app.rent(RENTAL);
        operate(BikeOperation.MOVE_LOCK, new Destination(DestinationType.STATION, STATION, null, null), 60);

        clock.moveTo(START.plusSeconds(59).toZonedDateTime());
        on(AnomalyTargetType.BEACON, List.of(BEACON), RequestedAnomaly.BEACON_OFF);
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());
        on(AnomalyTargetType.BEACON, List.of("001-B018"), RequestedAnomaly.BEACON_OFF);

        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "OPEN");
        assertThat(app.devices().location(deviceId)).containsEntry("location_type", "MOVING");
    }

    @Test
    @DisplayName("F-SIM-04 자전거가 연결되지 않은 가상 단말도 바꾸고, 보낼 시각은 정하지 않는다")
    void changesUnlinkedDevice() {
        app.rent(RENTAL);
        onDevice(RequestedAnomaly.LTE_DOWN);
        app.devices().changeBike(BIKE, 2, null);
        events.clear();

        assertThat(offDevice(RequestedAnomaly.LTE_DOWN).getOutcome()).isEqualTo(AnomalyOutcome.TURNED_OFF);
        assertThat(onDevice(RequestedAnomaly.REBOOT).getOutcome()).isEqualTo(AnomalyOutcome.DONE);

        assertThat(app.devices().device(deviceId))
                .containsEntry("bike_no", null)
                .containsEntry("next_event_send_at", null)
                .containsEntry("boot_no", 2L);
        assertThat(events.stream(SendEvents.Requested.class)).isEmpty();
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        assertThat(app.devices().actions("ANOMALY_OFF"))
                .singleElement()
                .satisfies(action -> assertThat(action).containsEntry("bike_no", null));
    }

    @ParameterizedTest
    @CsvSource({
        "BEACON,LTE_DOWN,true",
        "BEACON,FORCE_OPEN,true",
        "DEVICE,BEACON_OFF,true",
        "DEVICE,CANCEL_DECLINE,false",
        "PG,GPS_NONE,true",
        "DEVICE,FORCE_OPEN,false",
        "DEVICE,REBOOT,false"
    })
    @DisplayName("F-SIM-04 E1 대상에 맞지 않는 재현과 한 번 일어나는 재현을 끄는 요청은 거절한다")
    void rejectsMismatch(AnomalyTargetType targetType, RequestedAnomaly anomaly, boolean isEnabled) {
        List<String> targetIds = switch (targetType) {
            case DEVICE -> List.of(deviceId);
            case BEACON -> List.of(BEACON);
            case PG -> null;
        };

        assertRejected(
                command(targetType, targetIds, anomaly, isEnabled), SimulatorErrorCode.SIM_ANOMALY_TARGET_MISMATCH);
    }

    @ParameterizedTest
    @EnumSource(
            value = AnomalyTargetType.class,
            names = {"DEVICE", "BEACON"})
    @DisplayName("F-SIM-04 2단계 없는 대상이 하나라도 있으면 전체를 거절하고 아무것도 바꾸지 않는다")
    void rejectsMissingTarget(AnomalyTargetType targetType) {
        boolean isDevice = targetType == AnomalyTargetType.DEVICE;

        assertRejected(
                command(
                        targetType,
                        List.of(isDevice ? deviceId : BEACON, "없는 대상"),
                        isDevice ? RequestedAnomaly.REBOOT : RequestedAnomaly.BEACON_OFF,
                        true),
                SimulatorErrorCode.SIM_TARGET_NOT_FOUND);

        assertThat(app.devices().device(deviceId)).containsEntry("boot_no", 1L);
    }

    @Test
    @DisplayName("F-SIM-04 입력 결제 시뮬레이터에 대상 번호를 보내거나, 단말·비콘에 보내지 않으면 거절한다")
    void rejectsWrongTargetIds() {
        assertRejected(
                command(AnomalyTargetType.PG, List.of("PG"), RequestedAnomaly.CANCEL_DECLINE, true),
                SimulatorErrorCode.SIM_INVALID_REQUEST);
        assertRejected(
                command(AnomalyTargetType.DEVICE, null, RequestedAnomaly.GPS_NONE, true),
                SimulatorErrorCode.SIM_INVALID_REQUEST);
        assertRejected(
                command(AnomalyTargetType.BEACON, null, RequestedAnomaly.BEACON_OFF, true),
                SimulatorErrorCode.SIM_INVALID_REQUEST);
    }

    private void assertRejected(SwitchAnomalyCommand command, SimulatorErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> switchAnomaly.execute(command))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
        assertThat(app.devices().count("anomaly_setting")).isZero();
        assertThat(app.devices().count("console_action")).isEqualTo(setupActions());
    }

    /** 시험을 준비하며 남은 키 적재와 공통 설정의 조작 기록 */
    private int setupActions() {
        return app.devices().actions("KEY_LOAD").size()
                + app.devices().actions("COMMON_KEY_SET").size();
    }

    private AnomalyTargetResult onDevice(RequestedAnomaly anomaly) {
        return on(AnomalyTargetType.DEVICE, List.of(deviceId), anomaly)
                .getResults()
                .getFirst();
    }

    private AnomalyTargetResult offDevice(RequestedAnomaly anomaly) {
        return off(AnomalyTargetType.DEVICE, List.of(deviceId), anomaly)
                .getResults()
                .getFirst();
    }

    private SwitchAnomalyResult on(
            AnomalyTargetType targetType, @Nullable List<String> targetIds, RequestedAnomaly anomaly) {
        return switchAnomaly.execute(command(targetType, targetIds, anomaly, true));
    }

    private SwitchAnomalyResult off(
            AnomalyTargetType targetType, @Nullable List<String> targetIds, RequestedAnomaly anomaly) {
        return switchAnomaly.execute(command(targetType, targetIds, anomaly, false));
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

    private void operate(BikeOperation operation, @Nullable Destination destination, @Nullable Integer travelSeconds) {
        operateBike.execute(OperateBikeCommand.builder()
                .operatorId(ROOT)
                .bikeNo(BIKE)
                .operation(operation)
                .destination(destination)
                .travelSeconds(travelSeconds)
                .build());
    }

    private OffsetDateTime nextSendAt() {
        return app.devices()
                .jdbc()
                .sql("SELECT next_event_send_at FROM virtual_device WHERE device_id = ?")
                .param(deviceId)
                .query(OffsetDateTime.class)
                .single();
    }

    private boolean isFullyLocked() {
        return app.devices()
                .jdbc()
                .sql("SELECT is_fully_locked FROM lock_result")
                .query(Boolean.class)
                .single();
    }
}
