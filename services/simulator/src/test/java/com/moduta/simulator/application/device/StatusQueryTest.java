package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.device.dto.AnomalyResult;
import com.moduta.simulator.application.device.dto.BeaconResult;
import com.moduta.simulator.application.device.dto.ConsoleActionResult;
import com.moduta.simulator.application.device.dto.CopySyncResult;
import com.moduta.simulator.application.device.dto.DeviceResult;
import com.moduta.simulator.application.device.dto.GetReadinessResult;
import com.moduta.simulator.application.device.dto.ListBeaconsCommand;
import com.moduta.simulator.application.device.dto.ListConsoleActionsCommand;
import com.moduta.simulator.application.device.dto.ListDevicesCommand;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.PlaceBikesCommand;
import com.moduta.simulator.application.device.dto.ReplaceServerKeysCommand;
import com.moduta.simulator.application.device.dto.ServerKeyResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.action.ConsoleTargetType;
import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import com.moduta.simulator.domain.device.DestinationType;
import com.moduta.simulator.domain.device.PlaceType;
import com.moduta.simulator.domain.device.TestKeys;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class StatusQueryTest {

    @Autowired
    ListDevices listDevices;

    @Autowired
    ListBeacons listBeacons;

    @Autowired
    GetReadiness getReadiness;

    @Autowired
    ReconcileCopies reconcileCopies;

    @Autowired
    ListConsoleActions listConsoleActions;

    @Autowired
    PlaceBikes placeBikes;

    @Autowired
    OperateBike operateBike;

    @Autowired
    ReplaceServerKeys replaceServerKeys;

    @Autowired
    DeviceFixture fixture;

    @Autowired
    MovableClock clock;

    @BeforeEach
    void resetClock() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
    }

    @Test
    @DisplayName("F-SIM-05 1단계 가상 단말의 연결, 위치, 세션, 미전송 사건, 켜진 재현을 보여 준다")
    void showsDevice() {
        fixture.changeStation("001-S1", 1, 5, "OPERATING");
        TestKeys keys = TestKeys.create();
        fixture.load(keys);
        fixture.changeBike("001-000001", 1, keys);
        String deviceId = fixture.deviceOf(keys);
        place("001-000001");
        fixture.addSession(deviceId, true);
        fixture.addPendingEvent(deviceId);
        fixture.turnOn("DEVICE", deviceId, "BLE_NO_RESPONSE");

        DeviceResult device = devices("001", null, null, null, 50).items().getFirst();

        assertThat(device.getDeviceId()).isEqualTo(deviceId);
        assertThat(device.getBikeNo()).isEqualTo("001-000001");
        assertThat(device.getTenantId()).isEqualTo("001");
        assertThat(device.getLocationType()).isEqualTo("STATION");
        assertThat(device.getStationId()).isEqualTo("001-S1");
        assertThat(device.getLatitude()).isEqualTo(37.5665);
        assertThat(device.getLongitude()).isEqualTo(126.978);
        assertThat(device.getLockState()).isEqualTo("LOCKED");
        assertThat(device.isHasSession()).isTrue();
        assertThat(device.getPendingEventCount()).isOne();
        assertThat(device.getAckedSeq()).isZero();
        assertThat(device.getLastReportAt()).isNull();
        assertThat(device.getKeyFingerprint()).isEqualTo(keys.fingerprint());
        assertThat(device.getAnomalies())
                .extracting(AnomalyResult::getAnomalyType)
                .containsExactly("BLE_NO_RESPONSE");
    }

    @Test
    @DisplayName("ERD 3.2 도착 시각이 지났으면 아직 확정하지 않았어도 도착한 곳으로 답하고, 대여소로 찾아도 나온다")
    void showsArrivedDevice() {
        fixture.changeStation("001-S1", 1, 5, "OPERATING");
        fixture.linked("001-000001");
        operateBike.execute(OperateBikeCommand.builder()
                .operatorId(DeviceTestConfig.ROOT)
                .bikeNo("001-000001")
                .operation(BikeOperation.MOVE)
                .destination(new Destination(DestinationType.STATION, "001-S1", null, null))
                .travelSeconds(60)
                .build());
        fixture.startMoving(fixture.linked("001-000002"));
        clock.moveTo(DeviceTestConfig.START.plusSeconds(59).toZonedDateTime());
        assertThat(devices(null, null, "001-S1", null, 50).items()).isEmpty();

        clock.moveTo(DeviceTestConfig.START.plusMinutes(10).toZonedDateTime());

        assertThat(devices(null, null, "001-S1", null, 50).items())
                .singleElement()
                .satisfies(device -> {
                    assertThat(device.getLocationType()).isEqualTo("STATION");
                    assertThat(device.getStationId()).isEqualTo("001-S1");
                    assertThat(device.getLatitude()).isEqualTo(37.5665);
                });
        assertThat(devices(null, "001-000002", null, null, 50)
                        .items()
                        .getFirst()
                        .getLocationType())
                .isEqualTo("STREET");
    }

    @Test
    @DisplayName("R-SIM-03 이동하는 사이 대여소의 좌표가 바뀌었으면, 도착을 확정하기 전에도 확정한 뒤와 같은 지금 대여소 좌표를 답한다")
    void showsCurrentStationCoordinates() {
        fixture.changeStation("001-S1", 1, 5, "OPERATING");
        fixture.linked("001-000001");
        operateBike.execute(OperateBikeCommand.builder()
                .operatorId(DeviceTestConfig.ROOT)
                .bikeNo("001-000001")
                .operation(BikeOperation.MOVE)
                .destination(new Destination(DestinationType.STATION, "001-S1", null, null))
                .travelSeconds(60)
                .build());
        fixture.relocateStation("001-S1", 2, 37.6, 127.1);
        clock.moveTo(DeviceTestConfig.START.plusSeconds(60).toZonedDateTime());

        DeviceResult arrived =
                devices(null, "001-000001", null, null, 50).items().getFirst();
        operateBike.execute(OperateBikeCommand.builder()
                .operatorId(DeviceTestConfig.ROOT)
                .bikeNo("001-000001")
                .operation(BikeOperation.STOP)
                .build());
        DeviceResult settled =
                devices(null, "001-000001", null, null, 50).items().getFirst();

        assertThat(List.of(arrived, settled))
                .extracting(DeviceResult::getLocationType, DeviceResult::getLatitude, DeviceResult::getLongitude)
                .containsOnly(tuple("STATION", 37.6, 127.1));
    }

    @Test
    @DisplayName("API-SIM-07 이동 중인 단말은 지금 계산한 좌표를, 창고에 있는 단말은 빈 좌표를 답한다")
    void showsCurrentCoordinates() {
        fixture.startMoving(fixture.linked("001-000001"));
        fixture.linked("001-000002");
        clock.advance(Duration.ofMinutes(3));

        List<DeviceResult> moving = devices("001", null, null, null, 50).items();

        assertThat(moving)
                .extracting(DeviceResult::getLocationType, DeviceResult::getLatitude, DeviceResult::getLongitude)
                .containsExactly(tuple("MOVING", 37.3, 127.3), tuple("WAREHOUSE", null, null));
        clock.advance(Duration.ofMinutes(30));
        assertThat(devices(null, "001-000001", null, null, 50)
                        .items()
                        .getFirst()
                        .getLatitude())
                .isEqualTo(38.0);
    }

    @Test
    @DisplayName("API-SIM-07 재부팅으로 세션 키를 버린 단말은 세션이 없다고 답하고, 연결 대기 단말은 목록에 넣지 않는다")
    void hidesClearedSessionAndWaitingDevice() {
        fixture.addSession(fixture.linked("001-000001"), false);
        fixture.load(TestKeys.create());

        assertThat(devices("001", null, null, null, 50).items())
                .singleElement()
                .satisfies(device -> assertThat(device.isHasSession()).isFalse());
    }

    @Test
    @DisplayName("API-SIM-07 식별번호 순서로 쪽을 나누고, 조건을 바꿔 커서를 쓰면 거절한다")
    void pagesDevices() {
        fixture.changeStation("001-S1", 1, 5, "OPERATING");
        for (int i = 3; i >= 1; i--) {
            fixture.linked("001-00000" + i);
        }
        fixture.linked("002-000001");
        place("001-000001", "001-000003");

        PageSlice<DeviceResult, String> first = devices("001", null, null, null, 2);
        PageSlice<DeviceResult, String> second = devices("001", null, null, first.nextKey(), 2);

        assertThat(first.items()).extracting(DeviceResult::getBikeNo).containsExactly("001-000001", "001-000002");
        assertThat(second.items()).extracting(DeviceResult::getBikeNo).containsExactly("001-000003");
        assertThat(second.nextKey()).isNull();
        assertThat(devices(null, null, "001-S1", null, 50).items())
                .extracting(DeviceResult::getBikeNo)
                .containsExactly("001-000001", "001-000003");
        assertRejected(() -> devices("002", null, null, first.nextKey(), 2));
        assertRejected(() -> devices(null, null, null, null, 2));
    }

    @Test
    @DisplayName("F-SIM-05 2단계 대여소의 비콘을 철거된 것까지 보여 주고, 다른 목록의 커서는 거절한다")
    void listsBeacons() {
        fixture.changeStation("001-S1", 1, 5, "OPERATING", "001-B1", "001-B2");
        fixture.changeStation("001-S1", 2, 5, "OPERATING", "001-B2");
        fixture.changeStation("002-S1", 1, 5, "OPERATING", "002-B1");
        fixture.turnOn("BEACON", "001-B2", "BEACON_OFF");

        PageSlice<BeaconResult, String> first = beacons("001", null, null, 1);
        PageSlice<BeaconResult, String> second = beacons("001", null, first.nextKey(), 1);

        assertThat(first.items())
                .extracting(BeaconResult::getBeaconId, BeaconResult::getStatus)
                .containsExactly(tuple("001-B1", "REMOVED"));
        assertThat(second.items()).singleElement().satisfies(beacon -> {
            assertThat(beacon.getStationId()).isEqualTo("001-S1");
            assertThat(beacon.getAnomalies())
                    .extracting(AnomalyResult::getAnomalyType)
                    .containsExactly("BEACON_OFF");
        });
        assertThat(beacons(null, "002-S1", null, 50).items()).hasSize(1);
        assertRejected(() -> beacons(null, null, null, 1));
        assertRejected(() -> devices("001", null, null, first.nextKey(), 1));
    }

    @Test
    @DisplayName("F-SIM-05 2단계 연결 수, 지자체별 단말 공통 설정, 결제 재현, 사본 대조 기록을 답한다. 키를 빠뜨린 지자체와 설정에 없는 지자체가 드러난다")
    void showsReadiness() {
        fixture.linked("001-000001");
        fixture.load(TestKeys.create(), TestKeys.create());
        String key = TestKeys.create().publicKey();
        for (String tenantId : List.of("001", "009")) {
            replaceServerKeys.execute(ReplaceServerKeysCommand.builder()
                    .operatorId(DeviceTestConfig.ROOT)
                    .tenantId(tenantId)
                    .signKeys(Map.of("rnt-" + tenantId + "-sign-202612-v1", key))
                    .sealPublicKey(key)
                    .build());
        }
        fixture.turnOn("PG", "PG", "CANCEL_NO_RESPONSE");
        reconcileCopies.execute();

        GetReadinessResult readiness = getReadiness.execute();

        assertThat(readiness.getLinkedDeviceCount()).isEqualTo(1);
        assertThat(readiness.getWaitingDeviceCount()).isEqualTo(2);
        assertThat(readiness.getServerKeys())
                .extracting(
                        ServerKeyResult::getTenantId,
                        ServerKeyResult::isConfigured,
                        ServerKeyResult::getSignKeyIds,
                        ServerKeyResult::isHasSealKey)
                .containsExactly(
                        tuple("001", true, List.of("rnt-001-sign-202612-v1"), true),
                        tuple("002", true, List.of(), false),
                        tuple("009", false, List.of("rnt-009-sign-202612-v1"), true));
        assertThat(readiness.getPgAnomalies())
                .extracting(AnomalyResult::getAnomalyType)
                .containsExactly("CANCEL_NO_RESPONSE");
        assertThat(readiness.getCopySyncs())
                .extracting(CopySyncResult::getTenantId, CopySyncResult::getSource, CopySyncResult::getLastSyncedAt)
                .containsExactly(
                        tuple("001", "BIKE", null),
                        tuple("001", "STATION", null),
                        tuple("002", "BIKE", null),
                        tuple("002", "STATION", null));
    }

    @Test
    @DisplayName("F-SIM-11 E3 식별번호를 뗀 단말에 남은 미전송 사건 수를 준비 상태에서 보여 준다")
    void showsEventsLeftOnUnlinkedDevice() {
        TestKeys keys = TestKeys.create();
        fixture.load(keys);
        fixture.changeBike("001-000001", 1, keys);
        fixture.addPendingEvent(fixture.deviceOf(keys));
        fixture.addPendingEvent(fixture.linked("001-000002"));
        assertThat(getReadiness.execute().getWaitingPendingEventCount()).isZero();

        fixture.changeBike("001-000001", 2, null);

        assertThat(getReadiness.execute().getWaitingPendingEventCount()).isOne();
    }

    @Test
    @DisplayName("F-SIM-05 E1 찾는 대상이 없으면 빈 목록을 답한다")
    void answersEmptyLists() {
        assertThat(devices("001", null, null, null, 50).items()).isEmpty();
        assertThat(devices(null, "001-000009", null, null, 50).nextKey()).isNull();
        assertThat(beacons(null, "001-S9", null, 50).items()).isEmpty();
        assertThat(actions("001-000009", null, null, null, 50).items()).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-05 2단계 조작 기록을 최근 것부터 답하고, 같은 시각의 기록도 쪽 사이에서 빠지지 않는다")
    void listsActions() {
        fixture.changeStation("001-S1", 1, 5, "OPERATING");
        String deviceId = fixture.linked("001-000001");
        fixture.linked("001-000002");
        clock.advance(Duration.ofMinutes(1));
        place("001-000001", "001-000002");

        PageSlice<ConsoleActionResult, String> first = actions(null, null, null, null, 1);
        PageSlice<ConsoleActionResult, String> second = actions(null, null, null, first.nextKey(), 1);
        PageSlice<ConsoleActionResult, String> rest = actions(null, null, null, second.nextKey(), 50);

        assertThat(List.of(
                        first.items().getFirst().getBikeNo(),
                        second.items().getFirst().getBikeNo()))
                .containsExactlyInAnyOrder("001-000001", "001-000002");
        assertThat(rest.items()).extracting(ConsoleActionResult::getActionType).containsExactly("KEY_LOAD", "KEY_LOAD");
        assertThat(rest.nextKey()).isNull();
        assertThat(actions("001-000001", null, null, null, 50).items())
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.getOperatorId()).isEqualTo(DeviceTestConfig.ROOT);
                    assertThat(action.getDetail()).hasToString("{\"placeType\":\"STATION\",\"stationId\":\"001-S1\"}");
                });
        assertThat(actions(null, ConsoleTargetType.DEVICE, deviceId, null, 50).items())
                .hasSize(1);
        assertRejected(() -> actions(null, null, deviceId, null, 50));
    }

    private static void assertRejected(ThrowingCallable call) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(SimulatorErrorCode.SIM_INVALID_REQUEST));
    }

    private void place(String... bikeNos) {
        placeBikes.execute(PlaceBikesCommand.builder()
                .operatorId(DeviceTestConfig.ROOT)
                .bikeNos(List.of(bikeNos))
                .placeType(PlaceType.STATION)
                .stationId("001-S1")
                .build());
    }

    private PageSlice<DeviceResult, String> devices(
            @Nullable String tenantId,
            @Nullable String bikeNo,
            @Nullable String stationId,
            @Nullable String cursor,
            int size) {
        return listDevices.execute(ListDevicesCommand.builder()
                .tenantId(tenantId)
                .bikeNo(bikeNo)
                .stationId(stationId)
                .cursor(cursor)
                .size(size)
                .build());
    }

    private PageSlice<BeaconResult, String> beacons(
            @Nullable String tenantId, @Nullable String stationId, @Nullable String cursor, int size) {
        return listBeacons.execute(ListBeaconsCommand.builder()
                .tenantId(tenantId)
                .stationId(stationId)
                .cursor(cursor)
                .size(size)
                .build());
    }

    private PageSlice<ConsoleActionResult, String> actions(
            @Nullable String bikeNo,
            @Nullable ConsoleTargetType targetType,
            @Nullable String targetId,
            @Nullable String cursor,
            int size) {
        return listConsoleActions.execute(ListConsoleActionsCommand.builder()
                .bikeNo(bikeNo)
                .targetType(targetType)
                .targetId(targetId)
                .cursor(cursor)
                .size(size)
                .build());
    }
}
