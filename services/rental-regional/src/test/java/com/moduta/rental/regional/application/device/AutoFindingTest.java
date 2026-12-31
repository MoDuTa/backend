package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.tenantEvent;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.ApplyTenantStatus;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.FieldSetup;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** F-RNT-09 A1·A2. 09:00에 부팅한 지 한 시간 된 단말이 보고하고, 자전거는 08:00에 미회수가 됐다. */
@CopyTest
class AutoFindingTest {

    private static final long HOUR = 3_600_000;
    private static final long MINUTE = 60_000;
    private static final OffsetDateTime LOST_AT = START.minusHours(1);
    private static final String BEACON = "001-B017";
    private static final String OTHER_STATION = "001-S2";
    private static final String OTHER_BEACON = "001-B018";

    @Autowired
    ReceiveStatusReport receiveStatusReport;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void register() {
        device = TestDevice.on(BIKE);
        applyBikeChange.execute(device.asset(1));
        applyStationChange.execute(station(STATION, 1, "OPERATING", BEACON), false);
        applyStationChange.execute(station(OTHER_STATION, 1, "OPERATING", OTHER_BEACON), false);
        fixture.setStock(STATION, 3, 1);
        fixture.restrict(BIKE, "UNRECOVERED", "R1", 1);
        lose("THEFT", null, null, LOST_AT);
    }

    @Test
    @DisplayName("F-RNT-09 A1, F-RNT-16 5단계 미회수가 된 뒤 자기 지자체 비콘을 인식한 채 잠겨 있으면 그 대여소의 대기로 되돌리고 이상 건을 남긴다")
    void findsAutomatically() {
        fixture.jdbc()
                .sql("UPDATE bike_usage SET is_long_unrecovered = true, long_change_seq = 1")
                .update();

        report(HOUR, "LOCKED", beacon(BEACON, HOUR - MINUTE), null);

        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", STATION)
                .containsEntry("unrecovered_reason", null)
                .containsEntry("is_long_unrecovered", false);
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("from_status", "UNRECOVERED")
                .containsEntry("to_status", "IDLE")
                .containsEntry("to_station_id", STATION)
                .containsEntry("cause_type", "AUTO_FOUND")
                .containsEntry("cause_id", null)
                .containsEntry("actor_id", null)
                .containsEntry("memo", null);
        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "AUTO_FOUND")
                .containsEntry("bike_no", BIKE)
                .containsEntry("station_id", STATION)
                .containsEntry("dedupe_key", null)
                .containsEntry("status", "OPEN");
        assertThat(json(fixture.texts("SELECT evidence::text FROM anomaly").getFirst()))
                .isEqualTo(json("""
                        {"unrecoveredReason":"THEFT","beaconId":"001-B017","beaconSeenAt":"2026-12-24T08:58:50+09:00"}
                        """));
        assertThat(OutboxEvents.all(fixture.jdbc()))
                .singleElement()
                .satisfies(event -> assertThat(event.payload()).isEqualTo(json("""
                        {"bikeNo":"001-000001","isLongUnrecovered":false,"longChangeSeq":2,
                         "changedAt":"2026-12-24T09:00:00+09:00"}
                        """)));
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 3);
    }

    @Test
    @DisplayName("F-RNT-09 A1 같은 인식을 담은 보고가 이어서 와도 한 번만 처리하고, 다시 미회수가 되면 새로 인식했을 때 이상 건을 더 남긴다")
    void findsOncePerLoss() {
        report(HOUR, "LOCKED", beacon(BEACON, HOUR), null);
        clock.advance(Duration.ofMinutes(10));
        report(HOUR + 10 * MINUTE, "LOCKED", beacon(BEACON, HOUR), null);
        assertThat(fixture.count("anomaly")).isOne();

        // 09:15에 다시 미회수가 됐다. 09:00의 인식으로는 되돌리지 않는다
        lose("THEFT", null, null, START.plusMinutes(15));
        clock.advance(Duration.ofMinutes(10));
        report(HOUR + 20 * MINUTE, "LOCKED", beacon(BEACON, HOUR), null);
        assertUnrecovered();
        assertThat(fixture.count("anomaly")).isOne();

        clock.advance(Duration.ofMinutes(10));
        report(HOUR + 30 * MINUTE, "LOCKED", beacon(BEACON, HOUR + 25 * MINUTE), null);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "IDLE");
        assertThat(fixture.count("anomaly WHERE anomaly_type = 'AUTO_FOUND'")).isEqualTo(2);
    }

    @ParameterizedTest(name = "보고하기 {0}분 전에 인식")
    @ValueSource(longs = {40, 1})
    @DisplayName("F-RNT-09 A2, D-RNT-238 자동 분실된 자전거가 분실 전 대여소 비콘을 인식한 채 잠겨 있으면 인식한 때와 상관없이 신호 복구로 되돌리고 이상 건을 남기지 않는다")
    void restoresSignal(long seenMinutesAgo) {
        lose("LOST", "AUTO", STATION, START.minusMinutes(30));

        report(HOUR, "LOCKED", beacon(BEACON, HOUR - seenMinutesAgo * MINUTE), null);

        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", STATION)
                .containsEntry("lost_cause", null)
                .containsEntry("pre_lost_station_id", null);
        assertThat(FieldSetup.lastHistory(fixture.jdbc())).containsEntry("cause_type", "SIGNAL_RESTORED");
        assertThat(fixture.count("anomaly")).isZero();
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 3);
    }

    @Test
    @DisplayName("F-RNT-09 A1 자동 분실된 자전거를 다른 대여소에서 인식했으면 자동 발견으로 처리한다")
    void findsAutoLostElsewhere() {
        lose("LOST", "AUTO", STATION, LOST_AT);

        report(HOUR, "LOCKED", beacon(OTHER_BEACON, HOUR), null);

        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("current_station_id", OTHER_STATION);
        assertThat(FieldSetup.lastHistory(fixture.jdbc())).containsEntry("cause_type", "AUTO_FOUND");
        assertThat(fixture.row("SELECT * FROM anomaly")).containsEntry("station_id", OTHER_STATION);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NOT_FOUND", "RECOVERY_FAIL"})
    @DisplayName("F-RNT-09 E4 미발견이나 회수 실패로 분실된 자전거는 분실 전 대여소여도 미회수가 되기 전에 인식한 비콘으로 되돌리지 않는다")
    void keepsWithOldBeacon(String lostCause) {
        lose("LOST", lostCause, STATION, START.minusMinutes(30));

        report(HOUR, "LOCKED", beacon(BEACON, HOUR - 40 * MINUTE), null);

        assertUnrecovered();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-09 A1 열려 있거나, 비콘이 없거나, 대여소 사본에 없는 비콘이면 자동으로 바꾸지 않는다")
    void keepsWithoutEvidence() {
        report(HOUR, "LOCKED", null, null);
        report(HOUR + 1, "LOCKED", beacon("001-B999", HOUR), otherBeacon("002", "002-B001", HOUR));
        assertThat(fixture.count("anomaly")).isZero();
        report(HOUR + 2, "OPEN", beacon(BEACON, HOUR), null);

        assertUnrecovered();
        assertThat(fixture.count("anomaly WHERE anomaly_type <> 'UNAUTHORIZED_OPEN'"))
                .isZero();
    }

    @Test
    @DisplayName("F-RNT-09 E2, D-RNT-239 미회수가 된 뒤 다른 지자체 비콘만 인식했으면 그대로 두고, 미회수 한 번에 지자체마다 이상 건을 하나 남긴다")
    void leavesFoundInOtherTenant() {
        report(HOUR, "LOCKED", null, otherBeacon("002", "002-B001", HOUR));

        assertUnrecovered();
        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "FOUND_OTHER_TENANT")
                .containsEntry("bike_no", BIKE)
                .containsEntry("station_id", null)
                .containsEntry("dedupe_key", "FOUND_OTHER_TENANT:001-000001:2026-12-23T23:00:00Z:002");
        assertThat(json(fixture.texts("SELECT evidence::text FROM anomaly").getFirst()))
                .isEqualTo(json("""
                        {"tenantId":"002","beaconId":"002-B001","beaconSeenAt":"2026-12-24T08:59:50+09:00"}
                        """));

        // 관리자가 닫은 뒤에 같은 지자체의 다른 비콘을 인식해도 다시 남기지 않는다
        fixture.jdbc().sql("""
                UPDATE anomaly SET status = 'CLOSED', closed_by = 'A1', closed_at = occurred_at
                """).update();
        report(HOUR + 10, "LOCKED", null, otherBeacon("002", "002-B002", HOUR + 5));
        assertThat(fixture.count("anomaly")).isOne();
        report(HOUR + 20, "LOCKED", null, otherBeacon("003", "003-B001", HOUR + 15));
        assertThat(fixture.count("anomaly")).isEqualTo(2);

        lose("THEFT", null, null, LOST_AT.plusMinutes(1));
        report(HOUR + 30, "LOCKED", null, otherBeacon("002", "002-B001", HOUR + 25));
        assertThat(fixture.count("anomaly")).isEqualTo(3);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-09 E2·E4 다른 지자체 비콘도 미회수가 된 뒤에 인식했을 때만 남긴다. 자기 지자체 비콘은 미회수 전의 인식이면 없는 것과 같다")
    void readsOnlyBeaconsAfterLoss() {
        lose("THEFT", null, null, START.minusMinutes(30));

        report(HOUR, "LOCKED", null, otherBeacon("002", "002-B001", HOUR - 40 * MINUTE));
        assertThat(fixture.count("anomaly")).isZero();

        report(HOUR + 1, "LOCKED", beacon(BEACON, HOUR - 40 * MINUTE), otherBeacon("002", "002-B001", HOUR));
        assertUnrecovered();
        assertThat(fixture.row("SELECT * FROM anomaly")).containsEntry("anomaly_type", "FOUND_OTHER_TENANT");
    }

    @Test
    @DisplayName("F-RNT-09 A1 두 지자체의 비콘을 모두 미회수 뒤에 인식했으면 자기 지자체 대여소에서 찾은 것으로 본다")
    void prefersOwnBeacon() {
        report(HOUR, "LOCKED", beacon(BEACON, HOUR), otherBeacon("002", "002-B001", HOUR));

        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("current_station_id", STATION);
        assertThat(fixture.row("SELECT * FROM anomaly")).containsEntry("anomaly_type", "AUTO_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNPLACED", "IDLE", "IN_TRANSIT", "IN_REPAIR"})
    @DisplayName("F-RNT-09 E3 미배치 자전거처럼 미회수가 아니면 비콘을 인식한 채 잠겨 있어도 바꾸지 않는다")
    void keepsOtherStatus(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        report(HOUR, "LOCKED", beacon(OTHER_BEACON, HOUR), otherBeacon("002", "002-B001", HOUR));

        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", status)
                .containsEntry("current_station_id", status.equals("IDLE") ? STATION : null);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-09 사전 조건, D-RNT-73 운영 종료한 지자체에서도 자동 발견은 한다")
    void findsAfterTenantEnded() {
        applyTenantStatus.execute(tenantEvent("APPLY", 1, 1, "ENDED", null));

        report(HOUR, "LOCKED", beacon(BEACON, HOUR), null);

        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "IDLE");
    }

    @Test
    @DisplayName("API-RNT-12 재부팅 전에 보낸 보고가 재부팅 뒤의 메시지보다 늦게 오면 자동 발견에 쓰지 않는다")
    void ignoresReportFromPreviousBoot() {
        receiveDeviceEvents.execute(device.eventReport(3, HOUR));
        receiveDeviceEvents.execute(device.eventReport(4, 1_000));

        report(HOUR + 1, "LOCKED", beacon(BEACON, HOUR), null);

        assertUnrecovered();
        assertThat(fixture.row("SELECT * FROM bike_last_seen")).containsEntry("seen_beacon_id", BEACON);
    }

    @Test
    @DisplayName("D-RNT-186 이전 단말 키로 온 보고는 자동 발견에 쓰지 않는다")
    void ignoresReportFromPreviousKey() {
        applyBikeChange.execute(TestDevice.on(BIKE).assetReplacing(device, START.plusMinutes(1), 2));

        report(HOUR, "LOCKED", beacon(BEACON, HOUR), null);

        assertUnrecovered();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-09 E2·E4 언제 인식했는지 알 수 없는 비콘은 미회수가 된 뒤의 인식으로 보지 않는다")
    void ignoresBeaconOfUnknownTime() {
        Map<String, Object> body = device.statusBody(5, MINUTE, "LOCKED");
        body.put("beacon", seenInBoot("001", BEACON, 4));
        body.put("otherBeacon", seenInBoot("002", "002-B001", 4));

        receiveStatusReport.execute(device.message(body));

        assertUnrecovered();
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("ERD 3.12 먼저 보낸 보고가 나중 보고보다 늦게 오면 자동 발견에 쓰지 않는다")
    void ignoresOlderReport() {
        report(HOUR, "LOCKED", null, null);

        report(HOUR - 1, "LOCKED", beacon(BEACON, HOUR - 1), null);

        assertUnrecovered();
    }

    private void lose(String reason, @Nullable String lostCause, @Nullable String preLostStationId, OffsetDateTime at) {
        fixture.jdbc()
                .sql("""
                        UPDATE bike_usage SET usage_status = 'UNRECOVERED', unrecovered_reason = :reason,
                            lost_cause = :lostCause, pre_lost_station_id = :preLostStationId,
                            current_station_id = NULL, state_changed_at = :at
                        """)
                .param("reason", reason)
                .param("lostCause", lostCause)
                .param("preLostStationId", preLostStationId)
                .param("at", at)
                .update();
    }

    private void report(
            long elapsedMs,
            String lockState,
            @Nullable Map<String, Object> beacon,
            @Nullable Map<String, Object> otherBeacon) {
        Map<String, Object> body = device.statusBody(3, elapsedMs, lockState);
        body.put("beacon", beacon);
        body.put("otherBeacon", otherBeacon);
        receiveStatusReport.execute(device.message(body));
    }

    private void assertUnrecovered() {
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "UNRECOVERED")
                .containsEntry("current_station_id", null);
    }

    private static Map<String, Object> beacon(String beaconId, long elapsedMs) {
        return otherBeacon("001", beaconId, elapsedMs);
    }

    private static Map<String, Object> otherBeacon(String tenantId, String beaconId, long elapsedMs) {
        return Map.of("tenantId", tenantId, "beaconId", beaconId, "rssi", -55, "bootNo", 3, "elapsedMs", elapsedMs);
    }

    private static Map<String, Object> seenInBoot(String tenantId, String beaconId, long bootNo) {
        return Map.of("tenantId", tenantId, "beaconId", beaconId, "rssi", -55, "bootNo", bootNo, "elapsedMs", HOUR);
    }
}
