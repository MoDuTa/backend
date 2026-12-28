package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.AppFixture.TEMP_UNLOCK_REQUEST;
import static com.moduta.simulator.application.device.AppFixture.proof;
import static com.moduta.simulator.application.device.DeviceTestConfig.ROOT;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static com.moduta.simulator.domain.device.BikeOperation.LOCK;
import static com.moduta.simulator.domain.device.BikeOperation.MOVE;
import static com.moduta.simulator.domain.device.BikeOperation.MOVE_LOCK;
import static com.moduta.simulator.domain.device.BikeOperation.STOP;
import static com.moduta.simulator.domain.device.SessionRequestType.LOCK_RESULT;
import static com.moduta.simulator.domain.device.TestRental.SESSION_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.OperateBikeResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import com.moduta.simulator.domain.device.DestinationType;
import com.moduta.simulator.domain.device.LocationType;
import com.moduta.simulator.domain.device.LockOutcome;
import com.moduta.simulator.domain.device.LockState;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class OperateBikeTest {

    private static final String STATION = "001-S1";
    private static final Destination TO_STATION = new Destination(DestinationType.STATION, STATION, null, null);
    private static final Destination TO_POINT = point(37.5, 127.5);

    @Autowired
    OperateBike operateBike;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void createDevice() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
        app.devices().changeStation(STATION, 1, 10, "OPERATING", "001-B017", "001-B018");
    }

    @Test
    @DisplayName("F-SIM-03 기본 흐름 대여소로 옮겨 잠그면 세션을 버리고 대여 번호, 대표 비콘, GPS를 담은 잠금 결과를 남긴다")
    void movesAndLocks() {
        app.rent(RENTAL);
        byte[] sessionKeyEnc = (byte[]) app.session(deviceId).get("session_key_enc");
        clock.moveTo(START.plusMinutes(30).toZonedDateTime());

        OperateBikeResult result = operate(MOVE_LOCK, TO_STATION, null);

        assertThat(result)
                .usingRecursiveComparison()
                .isEqualTo(OperateBikeResult.builder()
                        .bikeNo(BIKE)
                        .locationType(LocationType.STATION)
                        .stationId(STATION)
                        .lockState(LockState.LOCKED)
                        .lockOutcome(LockOutcome.LOCKED)
                        .ownBeaconId("001-B017")
                        .build());
        SignedValue event = app.pendingEvents().getLast();
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), event)).isTrue();
        assertThat(TestRental.json(event).toString()).isEqualTo("""
                {"eventSeq":3,"eventType":"LOCK_RESULT","rentalId":"%s","requestId":null,"bootNo":1,"elapsedMs":1800000,\
                "content":{"isLeverLocked":true,"isSessionDiscarded":true,\
                "beacon":{"tenantId":"001","beaconId":"001-B017","rssi":-60},"otherBeacon":null,"gps":[%s]}}""".formatted(
                        RENTAL,
                        String.join(
                                ",",
                                List.of(
                                        "{\"latitude\":37.5665,\"longitude\":126.978,\"horizontalErrorM\":8.0}",
                                        "{\"latitude\":37.5665,\"longitude\":126.978,\"horizontalErrorM\":8.0}",
                                        "{\"latitude\":37.5665,\"longitude\":126.978,\"horizontalErrorM\":8.0}",
                                        "{\"latitude\":37.5665,\"longitude\":126.978,\"horizontalErrorM\":8.0}"))));
        assertThat(app.devices().count("device_session")).isZero();
        assertThat(lockResult())
                .containsEntry("event_seq", 3L)
                .containsEntry("is_fully_locked", true)
                .containsEntry("rental_id", RENTAL)
                .containsEntry("own_beacon_id", "001-B017")
                .containsEntry("signed_body", event.getPayload())
                .containsEntry("verify_key_enc", sessionKeyEnc);
        assertThat(measuredAt()).as("멈추자마자 잠그면 잠근 뒤 3초까지 4개다").containsExactly(at(1800), at(1801), at(1802), at(1803));
        assertThat(app.devices().actions("MOVE_LOCK")).singleElement().satisfies(action -> {
            assertThat(action)
                    .containsEntry("operator_id", ROOT)
                    .containsEntry("target_type", "DEVICE")
                    .containsEntry("target_id", deviceId)
                    .containsEntry("bike_no", BIKE);
            assertThat((String) action.get("detail"))
                    .contains("\"stationId\": \"001-S1\"")
                    .contains("\"lockOutcome\": \"LOCKED\"");
        });
    }

    @Test
    @DisplayName("F-SIM-09 A2 잠근 뒤 앱이 버린 세션의 키로 잠금 결과를 받아 간다")
    void givesLockResultToApp() {
        app.rent(RENTAL);

        operate(MOVE_LOCK, TO_STATION, null);

        assertThat(app.request(LOCK_RESULT, RENTAL, proof(SESSION_KEY, LOCK_RESULT, RENTAL, 1))
                        .getEvidence()
                        .encodedSignature())
                .isEqualTo(app.pendingEvents().getLast().encodedSignature());
    }

    @Test
    @DisplayName("F-SIM-03 5단계 비콘을 인식하지 못한 곳에서 잠그면 세션을 버리지 않고 대여 번호는 담는다")
    void keepsSessionWithoutBeacon() {
        app.rent(RENTAL);

        OperateBikeResult result = operate(MOVE_LOCK, TO_POINT, null);

        assertThat(result.getLocationType()).isEqualTo(LocationType.STREET);
        assertThat(result.getLockOutcome()).isEqualTo(LockOutcome.LOCKED);
        assertThat(result.getOwnBeaconId()).isNull();
        JsonNode event = lastEvent();
        assertThat(event.get("rentalId").asString()).isEqualTo(RENTAL);
        assertThat(event.at("/content/isSessionDiscarded").asBoolean()).isFalse();
        assertThat(event.at("/content/beacon").isNull()).isTrue();
        assertThat(event.at("/content/gps/0/latitude").asDouble()).isEqualTo(37.5);
        assertThat(app.session(deviceId)).containsEntry("rental_id", RENTAL);
    }

    @Test
    @DisplayName("S2 다른 지자체의 비콘만 인식하면 안내용으로만 담고 세션을 버리지 않는다")
    void seesOtherTenantBeacon() {
        app.devices().changeStation("002-S1", 1, 10, "OPERATING", "002-B002", "002-B001");
        app.rent(RENTAL);

        OperateBikeResult result =
                operate(MOVE_LOCK, new Destination(DestinationType.STATION, "002-S1", null, null), null);

        assertThat(result.getOwnBeaconId()).isNull();
        assertThat(result.getOtherBeaconTenantId()).isEqualTo("002");
        assertThat(result.getOtherBeaconId()).isEqualTo("002-B001");
        assertThat(lastEvent().at("/content/beacon").isNull()).isTrue();
        assertThat(lastEvent().at("/content/otherBeacon").toString())
                .isEqualTo("{\"tenantId\":\"002\",\"beaconId\":\"002-B001\",\"rssi\":-60}");
        assertThat(lockResult())
                .containsEntry("other_beacon_tenant_id", "002")
                .containsEntry("other_beacon_id", "002-B001");
        assertThat(app.devices().count("device_session")).isOne();
    }

    @Test
    @DisplayName("S2 E1 꺼짐 재현이 켜진 비콘과 철거된 비콘은 인식하지 않는다")
    void ignoresSilentBeacon() {
        app.devices().turnOn("BEACON", "001-B017", "BEACON_OFF");
        app.rent(RENTAL);
        assertThat(operate(MOVE_LOCK, TO_STATION, null).getOwnBeaconId()).isEqualTo("001-B018");

        app.devices().changeStation(STATION, 2, 10, "OPERATING", "001-B017");
        app.devices().open(deviceId);

        assertThat(operate(LOCK, null, null).getOwnBeaconId()).isNull();
        assertThat(app.devices().location(deviceId))
                .as("인식하지 못하면 움직일 때까지 마지막 기록이 남는다")
                .containsEntry("own_beacon_id", "001-B018");
        operate(MOVE, TO_POINT, null);
        assertThat(app.devices().location(deviceId)).containsEntry("own_beacon_id", null);
    }

    @Test
    @DisplayName("F-SIM-03 대여 없이 열린 자전거를 잠그면 대여 번호가 없는 잠금 결과를 남긴다")
    void locksWithoutRental() {
        app.devices().open(deviceId);

        assertThat(operate(MOVE_LOCK, TO_STATION, null).getLockOutcome()).isEqualTo(LockOutcome.LOCKED);

        assertThat(lastEvent().get("rentalId").isNull()).isTrue();
        assertThat(lastEvent().at("/content/isSessionDiscarded").asBoolean()).isFalse();
        assertThat(lockResult()).containsEntry("rental_id", null).containsEntry("verify_key_enc", null);
    }

    @Test
    @DisplayName("F-SIM-03 재부팅으로 세션 키를 버린 대여도 대여 번호를 담고 세션을 버린다")
    void locksAfterReboot() {
        app.devices().addSession(deviceId, RENTAL, false, START.plusHours(4));
        app.devices().open(deviceId);

        operate(MOVE_LOCK, TO_STATION, null);

        assertThat(lastEvent().get("rentalId").asString()).isEqualTo(RENTAL);
        assertThat(lastEvent().at("/content/isSessionDiscarded").asBoolean()).isTrue();
        assertThat(lockResult()).containsEntry("rental_id", RENTAL).containsEntry("verify_key_enc", null);
        assertThat(app.devices().count("device_session")).isZero();
    }

    @Test
    @DisplayName("F-SIM-03 A1 옮기기만 하면 잠금 상태를 그대로 두고, 차량의 좌표를 주지 않으면 마지막 좌표를 쓴다")
    void movesOnly() {
        operate(MOVE, TO_STATION, 0);

        OperateBikeResult result = operate(MOVE, new Destination(DestinationType.VEHICLE, null, null, null), null);

        assertThat(result.getLocationType()).isEqualTo(LocationType.VEHICLE);
        assertThat(result.getLockState()).isEqualTo(LockState.LOCKED);
        assertThat(result.getLockOutcome()).isNull();
        assertThat(app.devices().location(deviceId))
                .containsEntry("station_id", null)
                .containsEntry("latitude", new BigDecimal("37.5665000"))
                .containsEntry("longitude", new BigDecimal("126.9780000"));
        assertThat(app.devices().count("pending_event")).isZero();
        assertThat(app.devices().actions("MOVE")).hasSize(2);
    }

    @Test
    @DisplayName("F-SIM-03 A2 레버 덜 잠김 재현이면 열림과 세션을 그대로 두고 완전히 잠기지 않은 잠금 결과를 남긴다")
    void halfLocks() {
        app.devices().turnOn("DEVICE", deviceId, "LEVER_HALF_LOCKED");
        app.rent(RENTAL);

        OperateBikeResult result = operate(MOVE_LOCK, TO_STATION, null);

        assertThat(result.getLockOutcome()).isEqualTo(LockOutcome.HALF_LOCKED);
        assertThat(result.getLockState()).isEqualTo(LockState.OPEN);
        assertThat(result.getOwnBeaconId()).isEqualTo("001-B017");
        assertThat(lastEvent().at("/content/isLeverLocked").asBoolean()).isFalse();
        assertThat(lastEvent().at("/content/isSessionDiscarded").asBoolean()).isFalse();
        assertThat(lastEvent().at("/content/gps")).hasSize(4);
        assertThat(lockResult()).containsEntry("is_fully_locked", false).containsEntry("rental_id", RENTAL);
        assertThat(app.devices().count("lock_gps_point")).isEqualTo(4);
        assertThat(app.devices().count("device_session")).isOne();
    }

    @Test
    @DisplayName("F-SIM-03 A3 이동 중에 멈추면 지금 좌표의 길 위에 서고 도착 뒤 잠금 예약을 지우며, 이어서 잠글 수 있다")
    void stops() {
        app.rent(RENTAL);
        operate(MOVE, point(37.0, 127.0), null);
        operate(MOVE_LOCK, point(38.0, 128.0), 600);
        clock.moveTo(START.plusSeconds(150).toZonedDateTime());

        OperateBikeResult result = operate(STOP, null, null);

        assertThat(result.getLocationType()).isEqualTo(LocationType.STREET);
        assertThat(result.getArriveAt()).isNull();
        assertThat(result.getLockState()).isEqualTo(LockState.OPEN);
        assertThat(result.getLockOutcome()).isNull();
        assertThat(app.devices().location(deviceId))
                .containsEntry("latitude", new BigDecimal("37.2500000"))
                .containsEntry("longitude", new BigDecimal("127.2500000"))
                .containsEntry("is_lock_on_arrival", false)
                .containsEntry("move_arrive_at", null);
        clock.moveTo(START.plusSeconds(700).toZonedDateTime());
        operate(STOP, null, null);
        assertThat(app.devices().actions("STOP")).as("바꾼 것이 없으면 기록하지 않는다").hasSize(1);
        assertThat(operate(LOCK, null, null).getLockOutcome()).isEqualTo(LockOutcome.LOCKED);
        assertThat(lastEvent().at("/content/gps")).hasSize(5);
    }

    @Test
    @DisplayName("F-SIM-03 A3 D-SIM-41 도착 시각이 지난 뒤에 멈추면 도착한 것으로 보고 예약한 잠금을 한다")
    void stopsAfterArrival() {
        app.rent(RENTAL);
        operate(MOVE_LOCK, TO_STATION, 600);
        clock.moveTo(START.plusSeconds(600).toZonedDateTime());

        OperateBikeResult result = operate(STOP, null, null);

        assertThat(result.getLocationType()).isEqualTo(LocationType.STATION);
        assertThat(result.getLockState()).isEqualTo(LockState.LOCKED);
        assertThat(result.getLockOutcome()).isNull();
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L, 3L);
        assertThat(app.devices().actions("STOP")).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-03 2단계 D-SIM-41 도착한 뒤 먼저 온 잠그기는 예약한 잠금으로 답하고, 잠금 시각은 실제로 잠근 시각이다")
    void locksOnceAfterArrival() {
        app.rent(RENTAL);
        OperateBikeResult moving = operate(MOVE_LOCK, TO_STATION, 600);
        assertThat(moving.getLocationType()).isEqualTo(LocationType.MOVING);
        assertThat(moving.getArriveAt()).isEqualTo(START.plusSeconds(600));
        assertThat(moving.getLockOutcome()).isEqualTo(LockOutcome.PENDING_ARRIVAL);
        assertThat(moving.getLockState()).isEqualTo(LockState.OPEN);
        clock.moveTo(START.plusSeconds(645).toZonedDateTime());

        assertThat(operate(LOCK, null, null).getLockOutcome()).isEqualTo(LockOutcome.LOCKED);

        assertThat(app.pendingSeqs()).containsExactly(1L, 2L, 3L);
        assertThat(lastEvent().get("elapsedMs").asLong()).isEqualTo(645_000);
        assertThat(time(lockResult().get("locked_at"))).isEqualTo(at(645));
        assertThat(time(app.devices().location(deviceId).get("stopped_at"))).isEqualTo(at(600));
        assertThat(measuredAt()).containsExactly(at(644), at(645), at(646), at(647), at(648));
        assertThat(operate(LOCK, null, null).getLockOutcome()).isEqualTo(LockOutcome.ALREADY_LOCKED);
        assertThat(app.pendingSeqs()).hasSize(3);
    }

    @Test
    @DisplayName("F-SIM-03 D-SIM-41 도착한 뒤 다시 옮기면 예약한 잠금을 도착한 곳에서 먼저 하고 옮긴다")
    void locksBeforeMovingAgain() {
        app.rent(RENTAL);
        operate(MOVE_LOCK, TO_STATION, 60);
        clock.moveTo(START.plusSeconds(90).toZonedDateTime());

        OperateBikeResult result = operate(MOVE, TO_POINT, 60);

        assertThat(result.getLocationType()).isEqualTo(LocationType.MOVING);
        assertThat(result.getLockState()).isEqualTo(LockState.LOCKED);
        assertThat(lastEvent().at("/content/beacon/beaconId").asString()).isEqualTo("001-B017");
        assertThat(app.devices().location(deviceId))
                .containsEntry("move_from_latitude", new BigDecimal("37.5665000"))
                .containsEntry("own_beacon_id", null)
                .containsEntry("is_lock_on_arrival", false);
    }

    @Test
    @DisplayName("F-SIM-07 D-SIM-41 도착한 뒤 앱 요청이 먼저 오면 예약한 잠금을 하고 잠긴 상태로 답한다")
    void locksBeforeAnsweringApp() {
        app.rent(RENTAL);
        operate(MOVE_LOCK, TO_STATION, 60);
        clock.moveTo(START.plusSeconds(59).toZonedDateTime());
        assertThat(statusCheck().get("lockState").asString()).isEqualTo("OPEN");
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());

        JsonNode response = statusCheck();

        assertThat(response.get("lockState").asString()).isEqualTo("LOCKED");
        assertThat(response.get("hasSession").asBoolean()).isFalse();
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L, 3L);
    }

    @Test
    @DisplayName("D-SIM-40 도착한 뒤에도 가짜 후보에 온 요청은 진짜 가상 단말의 상태를 바꾸지 않는다")
    void fakeCandidateDoesNotLock() {
        app.devices().turnOn("DEVICE", deviceId, "FAKE_CANDIDATE");
        app.rent(RENTAL);
        operate(MOVE_LOCK, TO_STATION, 60);
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());

        app.respond().execute(app.fakeCandidate(), TestRental.token("STATUS_CHECK", BIKE, TEMP_UNLOCK_REQUEST, 1));

        assertThat(app.devices().device(deviceId)).containsEntry("lock_state", "OPEN");
        assertThat(app.devices().location(deviceId)).containsEntry("location_type", "MOVING");
    }

    @Test
    @DisplayName("F-SIM-03 E1 이미 잠겨 있으면 레버 덜 잠김 재현이 켜져 있어도 잠그지 않고 잠금 결과를 만들지 않는다")
    void doesNotLockTwice() {
        app.devices().turnOn("DEVICE", deviceId, "LEVER_HALF_LOCKED");

        OperateBikeResult result = operate(MOVE_LOCK, TO_STATION, null);

        assertThat(result.getLockOutcome()).isEqualTo(LockOutcome.ALREADY_LOCKED);
        assertThat(result.getLocationType()).isEqualTo(LocationType.STATION);
        assertThat(result.getOwnBeaconId()).isNull();
        assertThat(app.devices().count("pending_event")).isZero();
        assertThat(app.devices().count("lock_result")).isZero();
        assertThat(app.devices().actions("MOVE_LOCK")).hasSize(1);
    }

    @Test
    @DisplayName("F-SIM-03 E2 식별번호가 연결된 가상 단말이 없으면 거절한다")
    void rejectsUnlinkedBike() {
        app.devices().changeBike(BIKE, 2, null);

        assertRejected(SimulatorErrorCode.SIM_DEVICE_NOT_LINKED, LOCK, null, null);
    }

    @Test
    @DisplayName("F-SIM-03 E3 도착 대여소가 사본에 없으면 거절하고 옮기지 않는다")
    void rejectsUnknownStation() {
        assertRejected(
                SimulatorErrorCode.SIM_STATION_NOT_FOUND,
                MOVE,
                new Destination(DestinationType.STATION, "001-S9", null, null),
                null);

        assertThat(app.devices().location(deviceId)).containsEntry("location_type", "WAREHOUSE");
    }

    @ParameterizedTest
    @EnumSource(
            value = BikeOperation.class,
            names = {"MOVE", "LOCK", "MOVE_LOCK"})
    @DisplayName("F-SIM-03 E4 아직 도착하지 않은 이동 중이면 옮기기와 잠그기를 거절하고 이동을 그대로 둔다")
    void rejectsWhileMoving(BikeOperation operation) {
        app.rent(RENTAL);
        operate(MOVE_LOCK, TO_STATION, 600);
        Map<String, Object> before = app.devices().location(deviceId);
        clock.moveTo(START.plusSeconds(599).toZonedDateTime());

        assertRejected(SimulatorErrorCode.SIM_DEVICE_MOVING, operation, operation == LOCK ? null : TO_POINT, null);

        assertThat(app.devices().location(deviceId)).isEqualTo(before);
        assertThat(app.pendingSeqs()).hasSize(2);
    }

    static Stream<Arguments> wrongInputs() {
        return Stream.of(
                Arguments.of(MOVE, null, null),
                Arguments.of(MOVE_LOCK, null, 10),
                Arguments.of(LOCK, TO_POINT, null),
                Arguments.of(LOCK, null, 0),
                Arguments.of(STOP, TO_POINT, null),
                Arguments.of(STOP, null, 10),
                Arguments.of(MOVE, new Destination(DestinationType.STATION, null, null, null), null),
                Arguments.of(MOVE, new Destination(DestinationType.STATION, STATION, 37.0, 127.0), null),
                Arguments.of(MOVE, new Destination(DestinationType.POINT, null, null, null), null),
                Arguments.of(MOVE, new Destination(DestinationType.POINT, STATION, 37.0, 127.0), null),
                Arguments.of(MOVE, new Destination(DestinationType.VEHICLE, null, 37.0, null), null),
                // 창고에서는 좌표를 모른다
                Arguments.of(MOVE, new Destination(DestinationType.CENTER, null, null, null), 10));
    }

    @ParameterizedTest
    @MethodSource("wrongInputs")
    @DisplayName("API-SIM-05 조작이나 도착 위치의 종류에 맞지 않는 값은 거절하고 옮기지 않는다")
    void rejectsWrongInput(
            BikeOperation operation, @Nullable Destination destination, @Nullable Integer travelSeconds) {
        assertRejected(SimulatorErrorCode.SIM_INVALID_REQUEST, operation, destination, travelSeconds);

        assertThat(app.devices().location(deviceId)).containsEntry("location_type", "WAREHOUSE");
        assertThat(app.devices().count("console_action")).as("키 적재와 공개키 입력뿐이다").isEqualTo(2);
    }

    @Test
    @DisplayName("F-SIM-03 창고에서 좌표 없이 차량에 바로 실으면 좌표를 모르는 채로 옮긴다")
    void movesFromWarehouseWithoutPoint() {
        assertThat(operate(MOVE, new Destination(DestinationType.VEHICLE, null, null, null), null)
                        .getLocationType())
                .isEqualTo(LocationType.VEHICLE);

        assertThat(app.devices().location(deviceId)).containsEntry("latitude", null);
    }

    @Test
    @DisplayName("F-SIM-03 창고에서 좌표를 주고 이동 시간을 정하면 도착 좌표에서 떠난 것으로 한다")
    void movesFromWarehouse() {
        operate(MOVE, TO_POINT, 60);

        assertThat(app.devices().location(deviceId))
                .containsEntry("location_type", "MOVING")
                .containsEntry("move_from_latitude", new BigDecimal("37.5000000"))
                .containsEntry("move_to_latitude", new BigDecimal("37.5000000"));
    }

    @Test
    @DisplayName("R-SIM-06 GPS 없음 재현이면 빈 목록이고, GPS 어긋남 재현이면 모든 위치가 대여소에서 100m를 넘는다")
    void reproducesGpsAnomalies() {
        operate(MOVE, TO_STATION, null);
        app.devices().open(deviceId);
        app.devices().turnOn("DEVICE", deviceId, "GPS_OFFSET");
        clock.moveTo(START.plusMinutes(1).toZonedDateTime());
        operate(LOCK, null, null);

        assertThat(lastEvent().at("/content/gps")).hasSize(5).allSatisfy(point -> {
            double meters = (37.5665 - point.get("latitude").asDouble()) * 111_195;
            assertThat(meters).isBetween(140.0, 160.0);
            assertThat(point.get("horizontalErrorM").asDouble()).isEqualTo(8.0);
        });

        app.devices().turnOn("DEVICE", deviceId, "GPS_NONE");
        app.devices().open(deviceId);
        operate(LOCK, null, null);

        assertThat(lastEvent().at("/content/gps")).isEmpty();
        assertThat(app.devices().count("lock_gps_point")).as("이전 목록을 남기지 않는다").isZero();
    }

    @Test
    @DisplayName("ERD 3.8 창고에서 잠그면 좌표가 없어 GPS가 빈 목록이다")
    void locksInWarehouse() {
        app.devices().open(deviceId);

        assertThat(operate(LOCK, null, null).getLocationType()).isEqualTo(LocationType.WAREHOUSE);

        assertThat(lastEvent().at("/content/gps")).isEmpty();
    }

    @Test
    @DisplayName("R-SIM-06 서명 불일치 재현이면 잠금 결과를 다른 키로 서명한다")
    void signsWithOtherKey() {
        app.devices().turnOn("DEVICE", deviceId, "SIGNATURE_MISMATCH");
        app.devices().open(deviceId);

        operate(LOCK, null, null);

        assertThat(TestRental.isSignedBy(
                        app.publicKey(deviceId), app.pendingEvents().getLast()))
                .isFalse();
    }

    private OperateBikeResult operate(
            BikeOperation operation, @Nullable Destination destination, @Nullable Integer travelSeconds) {
        return operateBike.execute(command(operation, destination, travelSeconds));
    }

    private static OperateBikeCommand command(
            BikeOperation operation, @Nullable Destination destination, @Nullable Integer travelSeconds) {
        return OperateBikeCommand.builder()
                .operatorId(ROOT)
                .bikeNo(BIKE)
                .operation(operation)
                .destination(destination)
                .travelSeconds(travelSeconds)
                .build();
    }

    private void assertRejected(
            SimulatorErrorCode code,
            BikeOperation operation,
            @Nullable Destination destination,
            @Nullable Integer travelSeconds) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> operate(operation, destination, travelSeconds))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private JsonNode statusCheck() {
        return TestRental.json(
                app.sendToken("STATUS_CHECK", TEMP_UNLOCK_REQUEST, 1).getDeviceResponse());
    }

    private JsonNode lastEvent() {
        return TestRental.json(app.pendingEvents().getLast());
    }

    private Map<String, Object> lockResult() {
        return app.devices().jdbc().sql("SELECT * FROM lock_result").query().singleRow();
    }

    private List<OffsetDateTime> measuredAt() {
        return app.devices()
                .jdbc()
                .sql("SELECT measured_at FROM lock_gps_point ORDER BY point_seq")
                .query((rs, row) -> time(rs.getObject(1, OffsetDateTime.class)))
                .list();
    }

    private static Destination point(double latitude, double longitude) {
        return new Destination(DestinationType.POINT, null, latitude, longitude);
    }

    /** {@code START}에서 지난 초 */
    private static OffsetDateTime at(int seconds) {
        return time(START.plusSeconds(seconds));
    }

    private static OffsetDateTime time(Object value) {
        return switch (value) {
            case OffsetDateTime time -> time.withOffsetSameInstant(java.time.ZoneOffset.UTC);
            case java.sql.Timestamp time -> time.toInstant().atOffset(java.time.ZoneOffset.UTC);
            default -> throw new IllegalArgumentException(String.valueOf(value));
        };
    }
}
