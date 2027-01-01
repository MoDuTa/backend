package com.moduta.rental.regional.application.watch;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyPolicyChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveStatusReport;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.domain.copy.PolicyChange;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** F-RNT-20 2단계. 자전거는 하루 전부터 대여소에 있었고, 09:00에 부팅한 지 한 시간 된 단말이 마지막으로 보고했다. */
@CopyTest
class ConvertLostBikesTest {

    private static final long HOUR = 3_600_000;
    private static final String BEACON = "001-B017";
    private static final String OTHER_BIKE = "001-000002";
    private static final OffsetDateTime LOST_AT = START.plusHours(24);

    @Autowired
    ConvertLostBikes convertLostBikes;

    @Autowired
    ReceiveStatusReport receiveStatusReport;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    ApplyPolicyChange applyPolicyChange;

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
        fixture.setStock(STATION, 3, 1);
        FieldSetup.place(fixture.jdbc(), "IDLE");
        report(HOUR);
    }

    @Test
    @DisplayName("F-RNT-20 2단계 신호가 24시간 끊긴 대기 자전거를 미회수(분실)로 바꾸고 점검 지정, 재고, 이벤트를 함께 남긴다")
    void convertsLost() {
        runAt(LOST_AT.minusSeconds(1));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("is_signal_lost", false);

        runAt(LOST_AT);

        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "UNRECOVERED")
                .containsEntry("unrecovered_reason", "LOST")
                .containsEntry("lost_cause", "AUTO")
                .containsEntry("pre_lost_station_id", STATION)
                .containsEntry("current_station_id", null)
                .containsEntry("is_signal_lost", true)
                .containsEntry("is_long_unrecovered", false);
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("from_status", "IDLE")
                .containsEntry("to_status", "UNRECOVERED")
                .containsEntry("cause_type", "AUTO_LOST")
                .containsEntry("cause_id", null);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .singleElement()
                .satisfies(event -> assertThat(event.payload()).isEqualTo(json("""
                        {"bikeNo":"001-000001","reasonType":"COMM_FAULT","action":"SET","setSeq":1,
                         "occurredAt":"2026-12-25T09:00:00+09:00"}
                        """)));
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")).isEmpty();
        assertThat(availableCount()).isEqualTo(2);

        runAt(LOST_AT.plusMinutes(1));
        assertThat(OutboxEvents.all(fixture.jdbc())).hasSize(2);
    }

    @Test
    @DisplayName("F-RNT-20 2단계 신호 끊김 기준은 시행 중인 정책의 분실 기준을 따른다")
    void usesPolicy() {
        applyPolicyChange.execute(PolicyChange.deliver(
                PolicyVersion.of("P1", 1L, OffsetDateTime.parse("2026-12-01T00:00:00+09:00"), 5, 200, 5, null, 4, 48)));

        runAt(START.plusHours(48).minusSeconds(1));
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "IDLE");
        runAt(START.plusHours(48));
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "UNRECOVERED");
    }

    @Test
    @DisplayName("D-RNT-245 시행 중인 정책에 분실 기준이 비어 있으면 24시간을 쓴다")
    void usesDefaultWithoutLossHours() {
        applyPolicyChange.execute(PolicyChange.deliver(PolicyVersion.of(
                "P1", 1L, OffsetDateTime.parse("2026-12-01T00:00:00+09:00"), 5, 200, 5, null, 4, null)));

        runAt(LOST_AT.minusSeconds(1));
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "IDLE");
        runAt(LOST_AT);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "UNRECOVERED");
    }

    @Test
    @DisplayName("F-RNT-20 1·2단계 대여 중인 자전거의 신호 끊김 표시도 통신 장애가 있던 시간을 뺀다")
    void marksAfterOutage() {
        FieldSetup.place(fixture.jdbc(), "RIDING");
        WatchSetup.addOutage(fixture.jdbc(), START.plusHours(1), START.plusHours(3));

        runAt(LOST_AT.plusHours(2).minusSeconds(1));
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("is_signal_lost", false);
        runAt(LOST_AT.plusHours(2));
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("is_signal_lost", true);
    }

    @Test
    @DisplayName("F-RNT-20 2단계, D-RNT-241 거치한 자전거는 마지막 위치 확인이 오래됐어도 거치한 때부터 센다")
    void countsFromDocking() {
        WatchSetup.see(fixture.jdbc(), BIKE, START.minusDays(5));
        fixture.jdbc()
                .sql("UPDATE bike_usage SET state_changed_at = ?")
                .param(START)
                .update();

        runAt(LOST_AT.minusSeconds(1));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("is_signal_lost", false);
        runAt(LOST_AT);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "UNRECOVERED");
    }

    @Test
    @DisplayName("F-RNT-20 2단계, ERD 3.14 통신 이상이 이미 걸려 있으면 다시 지정하지 않고, 빌릴 수 없던 자전거라 재고도 그대로다")
    void keepsExistingRestriction() {
        FieldSetup.restrict(fixture.jdbc(), "COMM_FAULT", 1, 0);

        runAt(LOST_AT);

        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "UNRECOVERED");
        assertThat(fixture.count("usage_restriction")).isOne();
        assertThat(availableCount()).isEqualTo(3);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"RENT_PENDING", "RIDING", "TEMP_LOCKED", "UNRECOVERED"})
    @DisplayName("F-RNT-20 2단계, D-RNT-243 대기가 아닌 자전거는 신호 끊김 표시만 켜고, 단말 증거가 다시 오면 끈다")
    void marksOnly(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        runAt(LOST_AT);
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", status)
                .containsEntry("is_signal_lost", true);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();

        WatchSetup.see(fixture.jdbc(), BIKE, LOST_AT);
        runAt(LOST_AT.plusMinutes(1));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", status)
                .containsEntry("is_signal_lost", false);
    }

    @Test
    @DisplayName("D-RNT-241 위치를 확인한 적이 없는 미회수 자전거도 신호 끊김이다")
    void marksNeverSeen() {
        FieldSetup.place(fixture.jdbc(), "UNRECOVERED");
        fixture.jdbc().sql("DELETE FROM bike_last_seen").update();

        runAt(START);

        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("is_signal_lost", true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNPLACED", "IN_TRANSIT", "IN_REPAIR"})
    @DisplayName("F-RNT-20 미배치, 운송 중, 정비 중인 자전거는 보지 않고 남아 있던 신호 끊김 표시는 끈다")
    void ignoresUnwatched(String status) {
        FieldSetup.place(fixture.jdbc(), status);
        fixture.jdbc().sql("UPDATE bike_usage SET is_signal_lost = true").update();

        runAt(LOST_AT.plusDays(3));

        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", status)
                .containsEntry("is_signal_lost", false);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-243 분실 뒤에 통신 장애가 지난 시각으로 시작돼도 단말 증거가 없으면 신호 끊김 표시를 끄지 않는다")
    void keepsMarkInOutage() {
        runAt(LOST_AT);
        WatchSetup.addOutage(fixture.jdbc(), START.plusHours(1), LOST_AT);

        runAt(LOST_AT.plusMinutes(1));

        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("is_signal_lost", true);
    }

    @Test
    @DisplayName("F-RNT-20 한 대가 실패해도 나머지는 분실로 바꾸고 표시를 맞추며, 실패는 주기 작업의 실패로 남긴다")
    void continuesAfterFailure() {
        // 번호가 앞서 먼저 처리되고, 지정 순번이 겹쳐 바꾸지 못한다
        WatchSetup.addFleet(fixture.jdbc(), 0, 1, START);
        WatchSetup.breakSeq(fixture.jdbc(), "001-000000", "COMM_FAULT");
        WatchSetup.addFleet(fixture.jdbc(), 2, 1, START);
        FieldSetup.place(fixture.jdbc(), OTHER_BIKE, "RIDING", null);

        assertThatThrownBy(() -> runAt(LOST_AT)).isInstanceOf(RuntimeException.class);

        assertThat(WatchSetup.usage(fixture.jdbc(), "001-000000")).containsEntry("usage_status", "IDLE");
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "UNRECOVERED");
        assertThat(WatchSetup.usage(fixture.jdbc(), OTHER_BIKE)).containsEntry("is_signal_lost", true);
    }

    @Test
    @DisplayName("F-RNT-20 2단계, F-RNT-09 A2 자동 분실된 자전거가 분실 전 대여소의 비콘을 다시 인식하면 대기로 돌아오고 점검은 남는다")
    void restoresAfterSignal() {
        runAt(LOST_AT);

        clock.advance(Duration.ofHours(2));
        report(HOUR * 27);
        assertRestored();

        runAt(LOST_AT.plusHours(2).plusMinutes(1));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("is_signal_lost", false);
    }

    @Test
    @DisplayName("D-RNT-246 자동 분실 전에 보낸 상태 보고가 분실 뒤에 오면 대기로 되돌리고, 그 뒤로도 신호가 없으면 돌아온 때부터 다시 센다")
    void restoresByLateReport() {
        runAt(LOST_AT);

        // 분실 한 시간 전에 보낸 보고가 분실 5분 뒤에 온다
        OffsetDateTime restoredAt = LOST_AT.plusMinutes(5);
        clock.moveTo(restoredAt.toZonedDateTime());
        report(HOUR * 24);
        assertRestored();

        runAt(restoredAt.plusHours(24).minusSeconds(1));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("is_signal_lost", false);
        runAt(restoredAt.plusHours(24));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "UNRECOVERED")
                .containsEntry("lost_cause", "AUTO");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
        assertThat(availableCount()).isEqualTo(2);
    }

    private void assertRestored() {
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", STATION)
                .containsEntry("lost_cause", null)
                .containsEntry("is_signal_lost", false);
        assertThat(FieldSetup.lastHistory(fixture.jdbc())).containsEntry("cause_type", "SIGNAL_RESTORED");
        assertThat(fixture.restriction(BIKE, 1))
                .containsEntry("reason_type", "COMM_FAULT")
                .containsEntry("status", "ACTIVE");
        assertThat(availableCount()).isEqualTo(2);
    }

    private void runAt(OffsetDateTime time) {
        clock.moveTo(time.toZonedDateTime());
        convertLostBikes.execute();
    }

    /** 대여소의 비콘을 인식한 채 잠긴 단말의 상태 보고 */
    private void report(long elapsedMs) {
        Map<String, Object> body = device.statusBody(3, elapsedMs, "LOCKED");
        body.put(
                "beacon",
                Map.of("tenantId", "001", "beaconId", BEACON, "rssi", -55, "bootNo", 3, "elapsedMs", elapsedMs));
        receiveStatusReport.execute(device.message(body));
    }

    private int availableCount() {
        return (int) fixture.row("SELECT * FROM station_stock").get("available_count");
    }
}
