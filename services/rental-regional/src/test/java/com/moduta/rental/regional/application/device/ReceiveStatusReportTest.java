package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.util.RawValue;

@CopyTest
class ReceiveStatusReportTest {

    private static final long HOUR = 3_600_000;
    private static final long MINUTE = 60_000;

    @Autowired
    ReceiveStatusReport receiveStatusReport;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void register() {
        device = TestDevice.on(BIKE);
        applyBikeChange.execute(device.asset(1));
        // 자전거를 등록한 지 하루 뒤에 보고한다
        fixture.jdbc()
                .sql("UPDATE bike_usage SET state_changed_at = ?")
                .param(START.minusDays(1))
                .update();
    }

    @Test
    @DisplayName("F-RNT-16 3단계 위치는 가장 최근 GPS로, 잠금 상태·배터리·비콘·시각은 보고의 값으로 바꾼다")
    void updatesLastSeen() {
        Map<String, Object> body = device.statusBody(3, HOUR, "LOCKED");
        body.put("gps", List.of(gps("37.5668", "126.9785", HOUR), gps("37.5665", "126.978", HOUR - MINUTE)));
        body.put("beacon", beacon("001", "001-B017", 3, HOUR - MINUTE));
        body.put("otherBeacon", beacon("002", "002-B001", 3, HOUR));

        ReceiveDeviceMessageResult result = receiveStatusReport.execute(device.message(body));

        assertThat(result.getAckSeq()).isZero();
        assertThat(result.getDiscardedSeqs()).isEmpty();
        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("last_latitude", new BigDecimal("37.5668000"))
                .containsEntry("last_longitude", new BigDecimal("126.9785000"))
                .containsEntry("seen_beacon_id", "001-B017")
                .containsEntry("other_tenant_id", "002")
                .containsEntry("other_beacon_id", "002-B001")
                .containsEntry("is_locked", true)
                .containsEntry("battery_percent", 80);
        // 비콘은 기준점의 이른 쪽(07:59:50)으로 계산한다
        assertThat(fixture.count("bike_last_seen WHERE located_at = '2026-12-24T09:00:00+09:00'"
                        + " AND lte_received_at = located_at AND beacon_seen_at = '2026-12-24T08:58:50+09:00'"))
                .isOne();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("API 명세서 1.3 장치 번호에 한글이 든 비콘도 자기 지자체와 다른 지자체 모두 저장한다")
    void acceptsKoreanBeacon() {
        String longest = "002-" + "나".repeat(36);
        Map<String, Object> body = device.statusBody(3, HOUR, "LOCKED");
        body.put("beacon", beacon("001", "001-가1", 3, HOUR));
        body.put("otherBeacon", beacon("002", longest, 3, HOUR));

        receiveStatusReport.execute(device.message(body));

        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("seen_beacon_id", "001-가1")
                .containsEntry("other_beacon_id", longest);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "001-가 1",
                "001-가\\u30001",
                "001-1234567890123456789012345678901234567",
                "001-",
                "000-B017",
                "B017",
                "001-\\u0000",
                "001-\\ud800"
            })
    @DisplayName("API 명세서 1.3 Station이 정한 형식이 아니거나 DB가 담지 못하는 비콘 번호면 400이다")
    void rejectsInvalidBeaconId(String beaconId) {
        RawValue raw = new RawValue("\"" + beaconId + "\"");
        assertInvalid(
                "beacon", Map.of("tenantId", "001", "beaconId", raw, "rssi", -55, "bootNo", 3, "elapsedMs", HOUR));
        assertInvalid(
                "otherBeacon", Map.of("tenantId", "002", "beaconId", raw, "rssi", -70, "bootNo", 3, "elapsedMs", HOUR));
    }

    @Test
    @DisplayName("D-RNT-29 GPS가 없으면 위치는 그대로 두고 확인 시각만 바꾸며, 인식하지 못한 비콘은 지운다")
    void keepsPositionWithoutGps() {
        Map<String, Object> first = device.statusBody(3, HOUR, "LOCKED");
        first.put("gps", List.of(gps("37.5668", "126.9785", HOUR)));
        first.put("beacon", beacon("001", "001-B017", 3, HOUR));
        receiveStatusReport.execute(device.message(first));

        clock.advance(Duration.ofMinutes(10));
        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR + 10 * MINUTE, "LOCKED")));

        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("last_latitude", new BigDecimal("37.5668000"))
                .containsEntry("seen_beacon_id", null)
                .containsEntry("beacon_seen_at", null);
        assertThat(fixture.count("bike_last_seen WHERE located_at = '2026-12-24T09:10:00+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("F-RNT-16 3단계 GPS 없이 자기 지자체 비콘만 있으면 그 대여소의 좌표를 위치로 쓴다")
    void usesStationPosition() {
        applyStationChange.execute(station(STATION, 1, "OPERATING", "001-B017"), false);
        Map<String, Object> body = device.statusBody(3, HOUR, "LOCKED");
        body.put("beacon", beacon("001", "001-B017", 3, HOUR));

        receiveStatusReport.execute(device.message(body));

        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("last_latitude", new BigDecimal("37.5665000"))
                .containsEntry("last_longitude", new BigDecimal("126.9780000"));
    }

    @Test
    @DisplayName("D-RNT-29 GPS가 없고 인식한 비콘이 대여소 사본에도 없으면 위치를 그대로 둔다")
    void keepsPositionWithUnknownBeacon() {
        Map<String, Object> first = device.statusBody(3, HOUR, "LOCKED");
        first.put("gps", List.of(gps("37.5668", "126.9785", HOUR)));
        receiveStatusReport.execute(device.message(first));

        clock.advance(Duration.ofMinutes(10));
        Map<String, Object> second = device.statusBody(3, HOUR + 10 * MINUTE, "LOCKED");
        second.put("beacon", beacon("001", "001-B999", 3, HOUR + 10 * MINUTE));
        receiveStatusReport.execute(device.message(second));

        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("last_latitude", new BigDecimal("37.5668000"))
                .containsEntry("seen_beacon_id", "001-B999");
    }

    @Test
    @DisplayName("ERD 3.12 다른 지자체 번호의 비콘과 기준점이 없는 부팅에서 인식한 비콘은 남기지 않는다")
    void ignoresUnusableBeacon() {
        Map<String, Object> other = device.statusBody(3, HOUR, "LOCKED");
        other.put("beacon", beacon("002", "002-B001", 3, HOUR));
        receiveStatusReport.execute(device.message(other));
        assertThat(fixture.row("SELECT * FROM bike_last_seen")).containsEntry("seen_beacon_id", null);

        clock.advance(Duration.ofMinutes(10));
        Map<String, Object> rebooted = device.statusBody(5, MINUTE, "LOCKED");
        rebooted.put("beacon", beacon("001", "001-B017", 4, HOUR));
        receiveStatusReport.execute(device.message(rebooted));
        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("seen_beacon_id", null)
                .containsEntry("beacon_seen_at", null);
    }

    @ParameterizedTest(name = "재부팅 전 메시지를 이미 받음: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("R-RNT-06 재부팅 전 상태 보고가 늦게 왔을 때 그 부팅의 기준점이 없으면 비콘을 비우고, 있으면 인식한 시각으로 저장한다")
    void readsBeaconOfPreviousBoot(boolean hasAnchor) {
        if (hasAnchor) {
            receiveDeviceEvents.execute(device.eventReport(3, HOUR));
        }
        receiveDeviceEvents.execute(device.eventReport(4, 1_000));

        // 09:01에 비콘을 인식해 보낸 보고가 3시간 뒤에 온다
        clock.advance(Duration.ofHours(3));
        Map<String, Object> beforeReboot = device.statusBody(3, HOUR + MINUTE, "LOCKED");
        beforeReboot.put("beacon", beacon("001", "001-B017", 3, HOUR + MINUTE));
        receiveStatusReport.execute(device.message(beforeReboot));

        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("is_locked", true)
                .containsEntry("seen_beacon_id", hasAnchor ? "001-B017" : null);
        assertThat(fixture.count(
                        hasAnchor
                                ? "bike_last_seen WHERE beacon_seen_at = '2026-12-24T09:00:50+09:00'"
                                : "bike_last_seen WHERE beacon_seen_at IS NULL"))
                .isOne();
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at = '2026-12-24T09:00:00+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("ERD 3.12 먼저 보낸 보고가 늦게 오거나 같은 보고가 다시 와도 새 값을 덮지 않는다")
    void ignoresOlderReport() {
        Map<String, Object> newer = device.statusBody(3, HOUR + 10 * MINUTE, "LOCKED");
        clock.advance(Duration.ofMinutes(10));
        receiveStatusReport.execute(device.message(newer));

        clock.advance(Duration.ofMinutes(1));
        Map<String, Object> older = device.statusBody(3, HOUR, "OPEN");
        older.put("batteryPercent", 10);
        receiveStatusReport.execute(device.message(older));
        receiveStatusReport.execute(device.message(newer));

        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("is_locked", true)
                .containsEntry("battery_percent", 80);
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at = '2026-12-24T09:10:00+09:00'"))
                .isOne();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-16 3·6단계 재부팅 전 상태 보고가 재부팅 뒤의 보고보다 늦게 오면 사건만 처리하고 새 값과 수신 시각, LTE 이상을 바꾸지 않는다")
    void ignoresReportFromPreviousBoot() {
        // 재부팅 전 보고는 09:00:00에 보내 09:00:08에, 재부팅 뒤 보고는 09:00:04에 보내 09:00:05에 온다
        clock.advance(Duration.ofSeconds(5));
        receiveStatusReport.execute(device.message(device.statusBody(4, 1_000, "LOCKED")));
        fixture.restrict(BIKE, "LTE_FAULT", null, 1);

        clock.advance(Duration.ofSeconds(3));
        TestEvent event = TestEvent.lockWithoutRental(1, 3, HOUR);
        Map<String, Object> beforeReboot = device.statusBody(3, HOUR, "OPEN", event);
        beforeReboot.put("batteryPercent", 10);
        beforeReboot.put("gps", List.of(gps("37.5668", "126.9785", HOUR)));
        ReceiveDeviceMessageResult result = receiveStatusReport.execute(device.message(beforeReboot, event));

        assertThat(result.getAckSeq()).isEqualTo(1);
        assertThat(fixture.count("device_event")).isOne();
        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("is_locked", true)
                .containsEntry("battery_percent", 80)
                .containsEntry("last_latitude", null);
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at = '2026-12-24T09:00:05+09:00'"
                        + " AND located_at = lte_received_at"))
                .isOne();
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @ParameterizedTest(name = "나중 보고의 부팅 번호 {0}")
    @ValueSource(longs = {3, 4})
    @DisplayName("ERD 3.12 나중에 보낸 보고는 기준점이 좁혀져 계산한 시각이 앞 보고보다 일러도 반영한다")
    void appliesNewerReportWithEarlierTime(long bootNo) {
        long elapsedMs = bootNo == 3 ? HOUR + 5_000 : 1_000;
        // 09:00:00에 보낸 보고가 8초 늦게 와서 시각이 09:00:08로 계산된다
        clock.advance(Duration.ofSeconds(8));
        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR, "OPEN")));
        // 09:00:07.900에 보낸 사건 메시지가 바로 와서 기준점을 좁힌다
        clock.advance(Duration.ofMillis(100));
        receiveDeviceEvents.execute(device.eventReport(bootNo, elapsedMs + 2_900));
        // 09:00:05에 보낸 보고가 마지막에 온다
        clock.advance(Duration.ofMillis(100));
        receiveStatusReport.execute(device.message(device.statusBody(bootNo, elapsedMs, "LOCKED")));

        assertThat(fixture.row("SELECT * FROM bike_last_seen")).containsEntry("is_locked", true);
    }

    @Test
    @DisplayName("ERD 3.12 단말을 바꾸면 부팅 번호가 앞 단말보다 작아도 새 단말의 보고를 반영한다")
    void appliesReportFromReplacedDevice() {
        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR, "OPEN")));
        TestDevice replacing = TestDevice.on(BIKE);
        applyBikeChange.execute(replacing.assetReplacing(device, START.plusDays(1), 2));

        clock.advance(Duration.ofMinutes(10));
        receiveStatusReport.execute(replacing.message(replacing.statusBody(1, MINUTE, "LOCKED")));

        assertThat(fixture.row("SELECT * FROM bike_last_seen")).containsEntry("is_locked", true);
    }

    @ParameterizedTest(name = "사건 메시지를 {0}ms 뒤에 보냄")
    @ValueSource(longs = {0, 50})
    @DisplayName("F-RNT-16 3·4단계 거의 같은 때 보낸 사건 메시지가 먼저 반영돼도 상태 보고의 값과 무단 열림을 잃지 않는다")
    void appliesReportAfterEvents(long sentLater) {
        receiveDeviceEvents.execute(device.eventReport(3, HOUR + sentLater, TestEvent.lockWithoutRental(1, 3, HOUR)));
        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR, "OPEN")));

        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("is_locked", false)
                .containsEntry("battery_percent", 80);
        // 수신 시각은 먼저 반영한 사건 메시지의 것보다 앞으로 되돌리지 않는다
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at = '2026-12-24T09:00:00+09:00'"
                        + " AND located_at = lte_received_at"))
                .isOne();
        assertThat(fixture.row("SELECT * FROM anomaly")).containsEntry("anomaly_type", "UNAUTHORIZED_OPEN");
    }

    @Test
    @DisplayName("F-RNT-16 4단계 대여 없이 열려 있으면 무단 열림을 하루 한 건 남긴다(D-RNT-187)")
    void leavesUnauthorizedOpen() {
        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR, "OPEN")));
        clock.advance(Duration.ofMinutes(10));
        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR + 10 * MINUTE, "OPEN")));

        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "UNAUTHORIZED_OPEN")
                .containsEntry("bike_no", BIKE)
                .containsEntry("dedupe_key", "UNAUTHORIZED_OPEN:001-000001:2026-12-24");
        assertThat(fixture.row("SELECT * FROM bike_last_seen")).containsEntry("is_locked", false);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "usage_status = 'RIDING', rental_id = '001-R1'",
                "usage_status = 'RENT_PENDING', rent_request_id = '001-R1'",
                // 09:00에 받은 보고는 08:59:50~09:00:00에 보냈다
                "state_changed_at = '2026-12-24T08:59:55+09:00'"
            })
    @DisplayName("F-RNT-16 4단계 대여나 대여 요청이 있거나, 이용 상태가 바뀌기 전에 보냈을 수 있는 보고면 무단 열림이 아니다")
    void allowsOpenInUse(String usage) {
        fixture.addRental("001-R1", BIKE, "U1", "RIDING");
        fixture.jdbc().sql("UPDATE bike_usage SET " + usage).update();

        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR, "OPEN")));

        assertThat(fixture.count("anomaly")).isZero();
        assertThat(fixture.row("SELECT * FROM bike_last_seen")).containsEntry("is_locked", false);
    }

    @ParameterizedTest(name = "재부팅 전 사건 메시지도 늦게 옴: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("F-RNT-16 4단계 재부팅 뒤의 메시지보다 늦게 온 재부팅 전 보고는 언제 보냈는지 몰라 무단 열림으로 보지 않는다")
    void ignoresOpenFromPreviousBoot(boolean isEventLate) {
        // 이용 상태는 08:30에 바뀌었다. 재부팅 전 보고는 그 전에 보냈지만 재부팅 뒤의 메시지보다 늦게 온다
        fixture.jdbc()
                .sql("UPDATE bike_usage SET state_changed_at = ?")
                .param(START.minusMinutes(30))
                .update();
        receiveDeviceEvents.execute(device.eventReport(4, MINUTE, TestEvent.lockWithoutRental(2, 4, MINUTE)));
        clock.advance(Duration.ofMinutes(1));
        TestEvent event = TestEvent.lockWithoutRental(1, 3, HOUR);
        if (isEventLate) {
            receiveDeviceEvents.execute(device.eventReport(3, HOUR, event));
        }

        ReceiveDeviceMessageResult result =
                receiveStatusReport.execute(device.message(device.statusBody(3, HOUR, "OPEN", event), event));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(fixture.row("SELECT * FROM bike_last_seen")).containsEntry("is_locked", false);
        assertThat(fixture.count("anomaly")).isZero();

        // 아직 열려 있으면 재부팅 뒤의 보고로 남는다
        clock.advance(Duration.ofMinutes(9));
        receiveStatusReport.execute(device.message(device.statusBody(4, 11 * MINUTE, "OPEN")));
        assertThat(fixture.row("SELECT * FROM anomaly")).containsEntry("anomaly_type", "UNAUTHORIZED_OPEN");
    }

    @Test
    @DisplayName("F-RNT-16 6단계 상태 보고가 다시 오면 LTE 이상을 해제한다")
    void clearsLteFault() {
        fixture.restrict(BIKE, "LTE_FAULT", null, 1);

        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR, "LOCKED")));

        assertThat(fixture.restriction(BIKE, 1))
                .containsEntry("status", "CLEARED")
                .containsEntry("clear_seq", 2L);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
    }

    @Test
    @DisplayName("D-RNT-188 보낸 지 25분이 지나 도착한 상태 보고는 사건만 처리하고, LTE 이상은 최신 보고가 와야 한 번 푼다")
    void keepsLteFaultOnLateReport() {
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 2, 5);
        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR, "LOCKED")));
        fixture.restrict(BIKE, "LTE_FAULT", null, 1);

        // 09:10에 보낸 보고가 10:00에 온다
        clock.advance(Duration.ofHours(1));
        TestEvent event = TestEvent.lockWithoutRental(1, 3, HOUR);
        ReceiveDeviceMessageResult late = receiveStatusReport.execute(
                device.message(device.statusBody(3, HOUR + 10 * MINUTE, "LOCKED", event), event));

        assertThat(late.getAckSeq()).isEqualTo(1);
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at = '2026-12-24T09:10:00+09:00'"))
                .isOne();
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();

        ReceiveDeviceMessageCommand latest = device.message(device.statusBody(3, 2 * HOUR, "LOCKED"));
        receiveStatusReport.execute(latest);
        receiveStatusReport.execute(latest);

        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "CLEARED");
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 3);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
    }

    @Test
    @DisplayName("API-RNT-12 함께 실린 사건은 API-RNT-11과 같이 저장하고 확인 순번을 돌려준다")
    void storesEvents() {
        TestEvent first = TestEvent.lockWithoutRental(1, 3, HOUR);
        TestEvent forged = TestEvent.lockWithoutRental(2, 3, HOUR).signedBy(TestDevice.on(BIKE));

        ReceiveDeviceMessageResult result = receiveStatusReport.execute(
                device.message(device.statusBody(3, HOUR, "LOCKED", first, forged), first, forged));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(result.getDiscardedSeqs()).containsExactly(2L);
        assertThat(fixture.count("device_event")).isOne();
    }

    @Test
    @DisplayName("D-RNT-189 옮긴 단말의 상태 보고에 앞 자전거의 사건이 실려도 위치와 잠금 상태는 새 자전거에만 반영한다")
    void acceptsEventOfPreviousBike() {
        String otherBike = "001-000002";
        fixture.addRental("001-R1", BIKE, device.publicKey(), "U1", "RIDING");
        TestDevice moved = device.movedTo(otherBike);
        applyBikeChange.execute(TestDevice.on(BIKE).asset(2));
        applyBikeChange.execute(moved.asset(1));
        TestEvent event = TestEvent.of(1, "SESSION_END", "001-R1", null, 3, HOUR);

        ReceiveDeviceMessageResult result =
                receiveStatusReport.execute(moved.message(moved.statusBody(3, HOUR, "LOCKED", event), event));

        assertThat(result.getAckSeq()).isEqualTo(1);
        assertThat(result.getDiscardedSeqs()).isEmpty();
        assertThat(fixture.row("SELECT * FROM device_event"))
                .containsEntry("bike_no", BIKE)
                .containsEntry("handling", "RECORDED");
        assertThat(fixture.row("SELECT * FROM bike_last_seen"))
                .containsEntry("bike_no", otherBike)
                .containsEntry("is_locked", true);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("D-RNT-186 이전 키로 온 상태 보고는 사건만 저장하고 위치·잠금 상태·무단 열림에는 쓰지 않는다")
    void ignoresContentFromPreviousKey() {
        TestDevice replaced = device;
        applyBikeChange.execute(TestDevice.on(BIKE).assetReplacing(replaced, START.plusMinutes(1), 2));
        TestEvent event = TestEvent.lockWithoutRental(1, 3, HOUR);

        ReceiveDeviceMessageResult result =
                receiveStatusReport.execute(replaced.message(replaced.statusBody(3, HOUR, "OPEN", event), event));

        assertThat(result.getAckSeq()).isEqualTo(1);
        assertThat(fixture.count("bike_last_seen")).isZero();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-16 E1 사본에 없는 키로 서명한 상태 보고는 거절하고 이상 건을 남긴다")
    void rejectsUnknownKey() {
        assertRejected(TestDevice.on(BIKE), RentalErrorCode.RNT_DEVICE_SIGNATURE_INVALID);
    }

    @Test
    @DisplayName("F-RNT-16 E1 현재 키를 적었어도 서명이 틀린 상태 보고는 거절하고 이상 건을 남긴다")
    void rejectsBadSignature() {
        TestDevice forger =
                new TestDevice(BIKE, device.publicKey(), TestDevice.on(BIKE).privateKey());

        assertRejected(forger, RentalErrorCode.RNT_DEVICE_SIGNATURE_INVALID);
    }

    @Test
    @DisplayName("F-RNT-16 E1 만료된 이전 키로 온 상태 보고는 거절하고 이상 건을 남긴다(D-RNT-146)")
    void rejectsExpiredKey() {
        applyBikeChange.execute(TestDevice.on(BIKE).assetReplacing(device, START, 2));

        assertRejected(device, RentalErrorCode.RNT_DEVICE_SIGNATURE_INVALID);
    }

    @Test
    @DisplayName("F-RNT-16 E2 등록되지 않은 자전거의 상태 보고는 버리고 이상 건을 남긴다")
    void rejectsUnknownBike() {
        assertRejected(TestDevice.on("001-000009"), RentalErrorCode.RNT_BIKE_NOT_FOUND);
    }

    private void assertRejected(TestDevice sender, RentalErrorCode code) {
        assertThatThrownBy(() -> receiveStatusReport.execute(sender.message(sender.statusBody(3, HOUR, "OPEN"))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(code));
        assertThat(fixture.count("bike_last_seen")).isZero();
        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "BAD_SIGNATURE")
                .containsEntry("bike_no", sender.bikeNo());
    }

    @Test
    @DisplayName("API-RNT-12 푼 항목이 계약과 다르면 400이고 아무것도 저장하지 않는다")
    void rejectsInvalidReport() {
        assertInvalid("lockState", "HALF_OPEN");
        assertInvalid("batteryPercent", 101);
        assertInvalid("hasSession", null);
        assertInvalid("gps", null);
        assertInvalid("gps", List.of(gps("90.1", "126.978", HOUR)));
        assertInvalid("beacon", Map.of("tenantId", "001", "beaconId", "001-B017", "rssi", -50));
        assertInvalid("beacon", Map.of("tenantId", "001", "beaconId", "001-B017", "bootNo", 3, "elapsedMs", HOUR));
        assertInvalid("otherBeacon", Map.of("tenantId", "002", "beaconId", "002-B001"));
        assertInvalid("otherBeacon", Map.of("tenantId", "002", "beaconId", "002-B001", "rssi", -70));
        assertInvalid("unlockRecords", List.of(Map.of("requestId", "001-R1", "isExecuted", true, "result", "?")));
        assertInvalid("eventSeqs", List.of(1));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"lockState", "hasSession", "batteryPercent", "gps", "unlockRecords", "beacon", "otherBeacon"})
    @DisplayName("API 명세서 1.3 값이 없는 항목은 null로 적으므로, 항목 자체가 빠진 상태 보고는 400이다")
    void requiresField(String field) {
        Map<String, Object> body = device.statusBody(3, HOUR, "LOCKED");
        body.remove(field);

        assertInvalidBody(field, body);
    }

    private void assertInvalid(String field, Object value) {
        Map<String, Object> body = device.statusBody(3, HOUR, "LOCKED");
        body.put(field, value);
        assertInvalidBody(field, body);
    }

    private void assertInvalidBody(String field, Map<String, Object> body) {
        assertThatThrownBy(() -> receiveStatusReport.execute(device.message(body)))
                .as(field)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_INVALID_REQUEST));
        assertThat(fixture.count("device_cursor")).isZero();
        assertThat(fixture.count("bike_last_seen")).isZero();
    }

    private static Map<String, Object> gps(String latitude, String longitude, long elapsedMs) {
        return Map.of(
                "latitude",
                new BigDecimal(latitude),
                "longitude",
                new BigDecimal(longitude),
                "horizontalErrorM",
                8.5,
                "elapsedMs",
                elapsedMs);
    }

    private static Map<String, Object> beacon(String tenantId, String beaconId, long bootNo, long elapsedMs) {
        return Map.of(
                "tenantId", tenantId, "beaconId", beaconId, "rssi", -55, "bootNo", bootNo, "elapsedMs", elapsedMs);
    }
}
