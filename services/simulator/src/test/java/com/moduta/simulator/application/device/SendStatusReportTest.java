package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.NEXT_RENTAL;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.domain.device.DueReport;
import com.moduta.simulator.domain.device.LocationType;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import com.moduta.simulator.domain.device.VirtualLocationRepository;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class SendStatusReportTest {

    private static final String STATION = "001-S1";
    private static final String POSITION = "{\"latitude\":37.5665,\"longitude\":126.978,\"horizontalErrorM\":8.0";

    @MockitoBean
    DeviceMessagePort rental;

    @Autowired
    SendStatusReport sendStatusReport;

    @Autowired
    VirtualLocationRepository locations;

    @Autowired
    VirtualDeviceRepository deviceRepository;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void createDevice() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
        app.devices().changeStation(STATION, 1, 10, "OPERATING", "001-B017");
    }

    @Test
    @DisplayName("F-SIM-10 기본 흐름 지금 상태와 미전송 사건을 원래 키로 서명해 보내고, 확인받은 사건을 지우고 받은 시각을 남긴다")
    void reports() {
        app.rent(RENTAL);
        place(LocationType.STATION, STATION, null, null, START.plusMinutes(3));
        app.devices().turnOn("DEVICE", deviceId, "SIGNATURE_MISMATCH");
        moveTo(300);
        List<String> stored =
                app.pendingEvents().stream().map(SignedValue::encodedSignature).toList();
        when(rental.sendStatusReport(any(), any(), any(), any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return 2L;
        });

        assertThat(sendStatusReport.execute(new DueReport(deviceId, BIKE))).isNull();

        ArgumentCaptor<String> deviceKey = ArgumentCaptor.captor();
        ArgumentCaptor<SignedValue> message = ArgumentCaptor.captor();
        ArgumentCaptor<List<SignedValue>> events = ArgumentCaptor.captor();
        verify(rental).sendStatusReport(eq(BIKE), deviceKey.capture(), message.capture(), events.capture());
        assertThat(Base64.getDecoder().decode(deviceKey.getValue())).isEqualTo(app.publicKey(deviceId));
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), message.getValue()))
                .isTrue();
        assertThat(TestRental.json(message.getValue()).toString()).isEqualTo("""
                {"bikeNo":"001-000123","bootNo":1,"elapsedMs":300000,"lockState":"OPEN","hasSession":true,\
                "batteryPercent":100,"gps":[%s],\
                "unlockRecords":[{"requestId":"%s","isExecuted":true,"result":"OPEN_CONFIRMED"}],\
                "beacon":{"tenantId":"001","beaconId":"001-B017","rssi":-60,"bootNo":1,"elapsedMs":300000},\
                "otherBeacon":null,"eventSeqs":[1,2]}""".formatted(
                        String.join(
                                ",",
                                POSITION + ",\"elapsedMs\":180000}",
                                POSITION + ",\"elapsedMs\":240000}",
                                POSITION + ",\"elapsedMs\":300000}"),
                        RENTAL));
        assertThat(events.getValue()).extracting(SignedValue::encodedSignature).containsExactlyElementsOf(stored);
        assertThat(app.pendingSeqs()).isEmpty();
        assertThat(app.devices().device(deviceId))
                .containsEntry("acked_seq", 2L)
                .containsEntry("next_event_send_at", null);
        assertThat(lastReportAt()).isEqualTo(START.plusSeconds(300));
    }

    @Test
    @DisplayName("F-SIM-10 1단계 R-SIM-03 이동 중이면 1분마다 지나온 좌표를 담고 비콘은 없다")
    void reportsMovingPositions() {
        app.devices().startMoving(deviceId);
        app.devices()
                .jdbc()
                .sql("UPDATE virtual_location SET is_lock_on_arrival = false")
                .update();
        moveTo(300);

        JsonNode report = report();

        assertThat(latitudes(report)).containsExactly(37.0, 37.1, 37.2, 37.3, 37.4, 37.5);
        assertThat(elapsed(report)).containsExactly(0L, 60_000L, 120_000L, 180_000L, 240_000L, 300_000L);
        assertThat(report.get("beacon").isNull()).isTrue();
        assertThat(report.get("hasSession").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("F-SIM-10 1단계 오래 멈춰 있으면 지난 10분의 좌표 10개를 담고, 방금 멈췄어도 지금 좌표는 담는다")
    void reportsTenMinutes() {
        place(LocationType.STATION, STATION, null, null, START);
        moveTo(3_600);
        assertThat(elapsed(report()))
                .containsExactlyElementsOf(LongStream.rangeClosed(51, 60)
                        .map(minute -> minute * 60_000)
                        .boxed()
                        .toList());

        place(LocationType.STREET, null, 37.1, 127.1, START.plusSeconds(3_590));
        assertThat(latitudes(report())).containsExactly(37.1);
    }

    @Test
    @DisplayName("F-SIM-10 2단계 재부팅했으면 그 뒤의 좌표만 담고 그전에 인식한 비콘은 담지 않는다")
    void dropsValuesBeforeReboot() {
        place(LocationType.STATION, STATION, null, null, START);
        report();
        app.devices().turnOn("BEACON", "001-B017", "BEACON_OFF");
        moveTo(120);
        assertThat(report().at("/beacon/elapsedMs").asLong())
                .as("꺼진 뒤에도 움직이지 않았으면 마지막에 인식한 비콘을 그때의 시각으로 담는다")
                .isZero();
        app.devices()
                .jdbc()
                .sql("UPDATE virtual_device SET boot_no = 2, booted_at = ?")
                .param(START.plusSeconds(100))
                .update();
        moveTo(170);

        JsonNode report = report();

        assertThat(report.get("bootNo").asLong()).isEqualTo(2);
        assertThat(elapsed(report)).containsExactly(10_000L, 70_000L);
        assertThat(report.get("beacon").isNull()).isTrue();
    }

    @Test
    @DisplayName("F-SIM-10 1단계 D-SIM-41 1분 주기보다 상태 보고가 먼저 와도 예약한 잠금을 하고 잠긴 상태와 잠금 결과를 싣는다")
    void locksArrivedBikeFirst() {
        app.rent(RENTAL);
        app.devices().startMoving(deviceId);
        moveTo(610);

        JsonNode report = report();

        assertThat(report.get("lockState").asString()).isEqualTo("LOCKED");
        assertThat(report.get("eventSeqs").toString()).isEqualTo("[1,2,3]");
        assertThat(latitudes(report)).containsExactly(38.0);
        assertThat(app.devices().location(deviceId)).containsEntry("location_type", "STREET");
    }

    @Test
    @DisplayName("F-SIM-10 E1 LTE 끊김 재현이면 보내지 않고, 예약한 잠금은 미전송 사건으로 남긴다")
    void doesNotSendWithoutLte() {
        app.rent(RENTAL);
        app.devices().startMoving(deviceId);
        app.devices().turnOn("DEVICE", deviceId, "LTE_DOWN");
        moveTo(600);

        assertThat(sendStatusReport.execute(new DueReport(deviceId, BIKE))).isNull();

        verify(rental, never()).sendStatusReport(any(), any(), any(), any());
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L, 3L);
        assertThat(app.devices().device(deviceId)).containsEntry("last_report_at", null);
    }

    @Test
    @DisplayName("F-SIM-10 E1 LTE 끊김 재현을 끄면 다음 상태 보고에 쌓인 사건까지 싣는다")
    void sendsAfterLteRecovers() {
        app.rent(RENTAL);
        app.devices().turnOn("DEVICE", deviceId, "LTE_DOWN");
        assertThat(sendStatusReport.execute(new DueReport(deviceId, BIKE))).isNull();
        verify(rental, never()).sendStatusReport(any(), any(), any(), any());
        app.devices().jdbc().sql("DELETE FROM anomaly_setting").update();
        when(rental.sendStatusReport(any(), any(), any(), any())).thenReturn(2L);

        assertThat(report().get("eventSeqs").toString()).isEqualTo("[1,2]");

        assertThat(app.pendingSeqs()).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-10 1단계 S2 다른 지자체의 비콘만 인식했으면 안내용 비콘으로만 싣는다")
    void reportsOtherTenantBeacon() {
        app.devices().changeStation("002-S1", 1, 10, "OPERATING", "002-B001");
        place(LocationType.STATION, "002-S1", null, null, START);
        moveTo(60);

        JsonNode report = report();

        assertThat(report.get("beacon").isNull()).isTrue();
        assertThat(report.get("otherBeacon").toString())
                .isEqualTo(
                        "{\"tenantId\":\"002\",\"beaconId\":\"002-B001\",\"rssi\":-60,\"bootNo\":1,\"elapsedMs\":60000}");
    }

    @Test
    @DisplayName("F-SIM-10 E2 GPS 없음 재현이면 빈 배열, GPS 어긋남 재현이면 어긋난 좌표를 담고 비콘은 그대로다")
    void reproducesGpsAnomalies() {
        place(LocationType.STATION, STATION, null, null, START);
        app.devices().turnOn("DEVICE", deviceId, "GPS_OFFSET");
        assertThat(latitudes(report())).containsExactly(37.56515);

        app.devices().turnOn("DEVICE", deviceId, "GPS_NONE");
        JsonNode report = report();

        assertThat(report.get("gps")).isEmpty();
        assertThat(report.at("/beacon/beaconId").asString()).isEqualTo("001-B017");
    }

    @Test
    @DisplayName("R-SIM-03 창고에 있으면 GPS도 비콘도 없는 상태를 보고한다")
    void reportsFromWarehouse() {
        JsonNode report = report();

        assertThat(report.get("gps")).isEmpty();
        assertThat(report.get("beacon").isNull()).isTrue();
        assertThat(report.get("lockState").asString()).isEqualTo("LOCKED");
    }

    @Test
    @DisplayName("F-SIM-10 E3 rental이 받지 못하면 까닭을 알리고 사건과 마지막 보고 시각을 그대로 둔다")
    void keepsEventsWithoutAnswer() {
        app.rent(RENTAL);
        when(rental.sendStatusReport(any(), any(), any(), any()))
                .thenThrow(RemoteCallException.error("gateway", 503, null));

        assertThat(sendStatusReport.execute(new DueReport(deviceId, BIKE)))
                .startsWith("001 ")
                .contains("503");

        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        assertThat(app.devices().device(deviceId)).containsEntry("last_report_at", null);
    }

    @Test
    @DisplayName("F-SIM-10 3단계 늦게 온 응답은 더 새 보고의 시각과 확인 순번을 되돌리지 않는다")
    void ignoresLateAnswer() {
        app.rent(RENTAL);
        moveTo(600);
        when(rental.sendStatusReport(any(), any(), any(), any())).thenAnswer(call -> {
            // 답을 기다리는 사이 다음 보고가 먼저 끝났다
            deviceRepository.recordReport(deviceId, START.plusSeconds(1_200));
            deviceRepository.acknowledgeIfHigher(deviceId, 2);
            return 1L;
        });

        sendStatusReport.execute(new DueReport(deviceId, BIKE));

        assertThat(lastReportAt()).isEqualTo(START.plusSeconds(1_200));
        assertThat(app.devices().device(deviceId)).containsEntry("acked_seq", 2L);
    }

    @Test
    @DisplayName("D-SIM-17 최근 하루의 요청과 해제 사건을 확인받지 못한 요청의 기록을 싣고, 실행하지 않았으면 결과 없음이다")
    void reportsUnlockRecords() {
        app.rent(RENTAL);
        app.lock(deviceId);
        moveTo(86_401);
        app.respondToRent(NEXT_RENTAL);
        String executed = "{\"requestId\":\"" + RENTAL + "\",\"isExecuted\":true,\"result\":\"OPEN_CONFIRMED\"}";
        String issued = "{\"requestId\":\"" + NEXT_RENTAL + "\",\"isExecuted\":false,\"result\":\"NONE\"}";
        when(rental.sendStatusReport(any(), any(), any(), any())).thenReturn(2L);

        assertThat(report().get("unlockRecords").toString()).isEqualTo("[" + executed + "," + issued + "]");
        assertThat(report().get("unlockRecords").toString())
                .as("하루가 지났고 rental이 확인했다")
                .isEqualTo("[" + issued + "]");
    }

    @Test
    @DisplayName("API-RNT-12 미전송 사건은 순번이 작은 것부터 100건까지만 싣는다")
    void limitsEvents() {
        app.fillPending(deviceId, RENTAL, 150);
        when(rental.sendStatusReport(any(), any(), any(), any())).thenReturn(100L);

        assertThat(report().get("eventSeqs")).hasSize(100);

        assertThat(app.pendingSeqs())
                .containsExactlyElementsOf(
                        LongStream.rangeClosed(101, 150).boxed().toList());
    }

    @Test
    @DisplayName("R-SIM-01 식별번호를 뗀 단말은 보고하지 않는다")
    void skipsUnlinkedDevice() {
        app.devices().changeBike(BIKE, 2, null);

        assertThat(sendStatusReport.execute(new DueReport(deviceId, BIKE))).isNull();

        verify(rental, never()).sendStatusReport(any(), any(), any(), any());
    }

    @Test
    @DisplayName("F-SIM-10 2단계 집은 뒤 다른 자전거에 이어진 단말은 새 자전거의 차례가 될 때까지 보고하지 않는다")
    void skipsDeviceMovedToOtherBike() {
        assertThat(sendStatusReport.execute(new DueReport(deviceId, "001-000999")))
                .isNull();

        verify(rental, never()).sendStatusReport(any(), any(), any(), any());
        assertThat(app.devices().device(deviceId)).containsEntry("last_report_at", null);
    }

    /** 한 번 보내고 마지막에 보낸 상태 보고를 푼다. */
    private JsonNode report() {
        assertThat(sendStatusReport.execute(new DueReport(deviceId, BIKE))).isNull();
        ArgumentCaptor<SignedValue> message = ArgumentCaptor.captor();
        verify(rental, atLeastOnce()).sendStatusReport(any(), any(), message.capture(), any());
        return TestRental.json(message.getValue());
    }

    private void place(LocationType type, String stationId, Double latitude, Double longitude, OffsetDateTime at) {
        locations.place(List.of(deviceId), type, stationId, latitude, longitude, at);
    }

    private void moveTo(int seconds) {
        clock.moveTo(START.plusSeconds(seconds).toZonedDateTime());
    }

    private OffsetDateTime lastReportAt() {
        return app.devices()
                .jdbc()
                .sql("SELECT last_report_at FROM virtual_device WHERE device_id = ?")
                .param(deviceId)
                .query((rs, row) -> rs.getObject(1, OffsetDateTime.class).withOffsetSameInstant(START.getOffset()))
                .single();
    }

    private static List<Double> latitudes(JsonNode report) {
        return values(report).map(point -> point.get("latitude").asDouble()).toList();
    }

    private static List<Long> elapsed(JsonNode report) {
        return values(report).map(point -> point.get("elapsedMs").asLong()).toList();
    }

    private static java.util.stream.Stream<JsonNode> values(JsonNode report) {
        JsonNode gps = report.get("gps");
        return IntStream.range(0, gps.size()).mapToObj(gps::get);
    }
}
