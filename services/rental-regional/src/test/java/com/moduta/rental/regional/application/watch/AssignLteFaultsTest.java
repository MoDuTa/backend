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
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveStatusReport;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.field.FieldSetup;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** F-RNT-20 3~4단계. 09:00에 부팅한 지 한 시간 된 단말이 마지막으로 보고했다. */
@CopyTest
class AssignLteFaultsTest {

    private static final long HOUR = 3_600_000;
    private static final long MINUTE = 60_000;
    private static final OffsetDateTime FAULT_AT = START.plusMinutes(25);

    @Autowired
    AssignLteFaults assignLteFaults;

    @Autowired
    ReceiveStatusReport receiveStatusReport;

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
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        fixture.setStock(STATION, 3, 1);
        FieldSetup.place(fixture.jdbc(), "IDLE");
        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR, "LOCKED")));
    }

    @Test
    @DisplayName("F-RNT-20 3단계 LTE가 25분 끊기면 LTE 이상을 한 번 지정하고 재고를 줄인다")
    void assigns() {
        runAt(FAULT_AT.minusSeconds(1));
        assertThat(fixture.count("usage_restriction")).isZero();

        runAt(FAULT_AT);
        runAt(FAULT_AT.plusMinutes(5));

        assertThat(fixture.row("SELECT * FROM usage_restriction"))
                .containsEntry("reason_type", "LTE_FAULT")
                .containsEntry("status", "ACTIVE")
                .containsEntry("repeat_station_id", null);
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("lte_fault_at", timestamp(FAULT_AT));
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .singleElement()
                .satisfies(event -> assertThat(event.payload()).isEqualTo(json("""
                        {"bikeNo":"001-000001","reasonType":"LTE_FAULT","action":"SET","setSeq":1,
                         "occurredAt":"2026-12-24T09:25:00+09:00"}
                        """)));
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
        assertThat(availableCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RNT-20 E2, F-RNT-16 6단계 LTE 메시지가 다시 오면 더 큰 순번으로 해제하고 재고를 되돌린다")
    void clearsWhenReceived() {
        runAt(FAULT_AT);

        clock.advance(Duration.ofMinutes(5));
        receiveStatusReport.execute(device.message(device.statusBody(3, HOUR + 30 * MINUTE, "LOCKED")));
        assignLteFaults.execute();

        assertThat(fixture.row("SELECT * FROM usage_restriction"))
                .containsEntry("status", "CLEARED")
                .containsEntry("clear_seq", 2L);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("lte_fault_at", null);
        assertThat(availableCount()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RENT_PENDING", "RIDING", "TEMP_LOCKED", "UNRECOVERED"})
    @DisplayName("F-RNT-20 3단계 대여 중이나 미회수인 자전거에도 LTE 이상을 지정한다. 대기가 아니라 재고는 그대로다")
    void assignsOutsideStation(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        runAt(FAULT_AT);

        assertThat(fixture.row("SELECT * FROM usage_restriction")).containsEntry("reason_type", "LTE_FAULT");
        assertThat(availableCount()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNPLACED", "IN_TRANSIT", "IN_REPAIR"})
    @DisplayName("F-RNT-20 미배치, 운송 중, 정비 중인 자전거에는 LTE 이상을 지정하지 않는다")
    void ignoresUnwatched(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        runAt(START.plusDays(3));

        assertThat(fixture.count("usage_restriction")).isZero();
    }

    @Test
    @DisplayName("F-RNT-20 3단계, D-RNT-241 거치한 자전거는 마지막 LTE 수신이 오래됐어도 거치한 때부터 25분을 센다")
    void countsFromDocking() {
        fixture.jdbc()
                .sql("UPDATE bike_usage SET state_changed_at = ?")
                .param(START.plusHours(3))
                .update();

        runAt(START.plusHours(3).plusMinutes(25).minusSeconds(1));
        assertThat(fixture.count("usage_restriction")).isZero();
        runAt(START.plusHours(3).plusMinutes(25));
        assertThat(fixture.count("usage_restriction")).isOne();
    }

    @Test
    @DisplayName("F-RNT-20 3단계, D-RNT-97 최근 7일에 3번째면 그때의 대여소를 남기고 통신 이상 점검도 지정한다")
    void requestsInspectionOnRepeat() {
        addClearedFault(BIKE, 1, FAULT_AT.minusDays(7).plusSeconds(1));
        addClearedFault(BIKE, 3, FAULT_AT.minusDays(1));

        runAt(FAULT_AT);

        assertThat(fixture.row("SELECT * FROM usage_restriction WHERE reason_type = 'LTE_FAULT' AND status = 'ACTIVE'"))
                .containsEntry("set_seq", 5L)
                .containsEntry("repeat_station_id", STATION);
        assertThat(fixture.row("SELECT * FROM usage_restriction WHERE reason_type = 'COMM_FAULT'"))
                .containsEntry("status", "ACTIVE");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .extracting(event -> event.payload().get("reasonType").asString())
                .containsExactly("LTE_FAULT", "COMM_FAULT");
        assertThat(availableCount()).isEqualTo(2);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-20 3단계, D-RNT-244 현재 대여소가 없는 자전거가 반복 끊김이면 대여소 없이 통신 이상 점검만 지정한다")
    void requestsInspectionWithoutStation() {
        FieldSetup.place(fixture.jdbc(), "RIDING");
        addClearedFault(BIKE, 1, FAULT_AT.minusDays(3));
        addClearedFault(BIKE, 3, FAULT_AT.minusDays(1));

        runAt(FAULT_AT);

        assertThat(fixture.row("SELECT * FROM usage_restriction WHERE reason_type = 'LTE_FAULT' AND status = 'ACTIVE'"))
                .containsEntry("repeat_station_id", null);
        assertThat(fixture.count("usage_restriction WHERE reason_type = 'COMM_FAULT'"))
                .isOne();
    }

    @Test
    @DisplayName("F-RNT-20 3단계 통신 이상이 이미 걸려 있으면 반복 끊김이어도 다시 지정하지 않는다")
    void keepsExistingInspection() {
        FieldSetup.restrict(fixture.jdbc(), "COMM_FAULT", 1, 0);
        addClearedFault(BIKE, 1, FAULT_AT.minusDays(3));
        addClearedFault(BIKE, 3, FAULT_AT.minusDays(1));

        runAt(FAULT_AT);

        assertThat(fixture.row("SELECT * FROM usage_restriction WHERE reason_type = 'LTE_FAULT' AND status = 'ACTIVE'"))
                .containsEntry("repeat_station_id", STATION);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .extracting(event -> event.payload().get("reasonType").asString())
                .containsExactly("LTE_FAULT");
    }

    @Test
    @DisplayName("F-RNT-20 3단계, D-RNT-97 7일이 지난 지정은 반복 끊김으로 세지 않는다")
    void forgetsOldFaults() {
        addClearedFault(BIKE, 1, FAULT_AT.minusDays(7));
        addClearedFault(BIKE, 3, FAULT_AT.minusDays(1));

        runAt(FAULT_AT);

        assertNotRepeated();
    }

    @Test
    @DisplayName("F-RNT-20 3단계, D-RNT-97 통신 이상이 풀리기 전의 지정은 반복 끊김으로 세지 않는다")
    void countsAfterInspection() {
        addClearedFault(BIKE, 1, FAULT_AT.minusDays(3));
        addClearedFault(BIKE, 3, FAULT_AT.minusDays(2));
        fixture.jdbc()
                .sql("""
                        INSERT INTO usage_restriction
                            (bike_no, reason_type, status, set_seq, applied_seq, occurred_at, requested_at, cleared_at)
                        VALUES (:bikeNo, 'COMM_FAULT', 'CLEARED', 1, 1, :at, :at, :clearedAt)
                        """)
                .param("bikeNo", BIKE)
                .param("at", FAULT_AT.minusDays(2))
                .param("clearedAt", FAULT_AT.minusDays(1))
                .update();
        fixture.jdbc()
                .sql("INSERT INTO restriction_seq (bike_no, reason_type, last_seq) VALUES (?, 'COMM_FAULT', 1)")
                .param(BIKE)
                .update();

        runAt(FAULT_AT);

        assertNotRepeated();
    }

    @ParameterizedTest(name = "지정하기 {0}분 전부터 {1}분 전까지 장애")
    @CsvSource({"60, 24", "-5, -8"})
    @DisplayName("F-RNT-20 1·3단계 끊기기 시작할 때부터 풀릴 때까지가 통신 장애와 겹친 지정은 반복 끊김으로 세지 않는다")
    void excludesOutage(int startMinutesBefore, int endMinutesBefore) {
        OffsetDateTime first = FAULT_AT.minusDays(2);
        addClearedFault(BIKE, 1, first);
        addClearedFault(BIKE, 3, FAULT_AT.minusDays(1));
        WatchSetup.addOutage(
                fixture.jdbc(), first.minusMinutes(startMinutesBefore), first.minusMinutes(endMinutesBefore));

        runAt(FAULT_AT);

        assertNotRepeated();
    }

    @Test
    @DisplayName("F-RNT-20 1·3단계 통신 장애가 끝난 뒤에 끊긴 지정은 반복 끊김으로 센다")
    void countsOutsideOutage() {
        OffsetDateTime first = FAULT_AT.minusDays(2);
        addClearedFault(BIKE, 1, first);
        addClearedFault(BIKE, 3, FAULT_AT.minusDays(1));
        WatchSetup.addOutage(fixture.jdbc(), first.minusMinutes(60), first.minusMinutes(25));
        WatchSetup.addOutage(fixture.jdbc(), first.plusMinutes(10), first.plusMinutes(20));

        runAt(FAULT_AT);

        assertThat(fixture.count("usage_restriction WHERE reason_type = 'COMM_FAULT'"))
                .isOne();
    }

    @Test
    @DisplayName("F-RNT-20 4단계, D-RNT-98·244 한 대여소에서 7일에 서로 다른 자전거 3대가 반복 끊김이면 이상 건을 남기고, 새 반복 끊김이 없으면 다시 남기지 않는다")
    void reportsShadow() {
        WatchSetup.addFleet(fixture.jdbc(), 2, 2, START);
        addRepeated("001-000002", 1, FAULT_AT.minusDays(2));
        addRepeated("001-000002", 3, FAULT_AT.minusDays(1));
        runAt(START);
        assertThat(fixture.count("anomaly")).isZero();

        addRepeated("001-000003", 1, FAULT_AT.minusDays(1));
        addClearedFault(BIKE, 1, FAULT_AT.minusDays(1));
        addClearedFault(BIKE, 3, FAULT_AT.minusHours(3));
        clock.moveTo(FAULT_AT.toZonedDateTime());
        see("001-000002", "001-000003");
        assignLteFaults.execute();

        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "LTE_SHADOW")
                .containsEntry("station_id", STATION)
                .containsEntry("bike_no", null)
                .containsEntry("dedupe_key", "LTE_SHADOW:001-S1:2026-12-24");
        assertThat(json(fixture.texts("SELECT evidence::text FROM anomaly").getFirst()))
                .isEqualTo(json("""
                        {"bikeNos":["001-000001","001-000002","001-000003"],
                         "lastRepeatedAt":"2026-12-24T09:25:00+09:00"}
                        """));

        // 관리자가 닫은 뒤에 다시 세어도, 날이 바뀌어도 같은 반복 끊김으로는 남기지 않는다
        fixture.jdbc().sql("""
                UPDATE anomaly SET status = 'CLOSED', closed_by = 'A1', closed_at = occurred_at
                """).update();
        clock.advance(Duration.ofDays(1));
        see("001-000002", "001-000003");
        assignLteFaults.execute();
        assertThat(fixture.count("anomaly")).isOne();

        // 다음 날 새로 반복 끊김이 생기면 새로 남긴다
        addRepeated("001-000002", 5, FAULT_AT.plusHours(20));
        assignLteFaults.execute();
        assertThat(fixture.texts("SELECT dedupe_key FROM anomaly ORDER BY dedupe_key"))
                .containsExactly("LTE_SHADOW:001-S1:2026-12-24", "LTE_SHADOW:001-S1:2026-12-25");
    }

    @Test
    @DisplayName("F-RNT-20 1·4단계, D-RNT-242 반복 끊김이 된 뒤에 그때가 통신 장애였던 것으로 판정되면 LTE 음영 의심에서 뺀다")
    void excludesOutageFromShadow() {
        WatchSetup.addFleet(fixture.jdbc(), 2, 2, START);
        OffsetDateTime first = FAULT_AT.minusDays(1);
        addRepeated("001-000002", 1, first);
        WatchSetup.addOutage(fixture.jdbc(), first.minusMinutes(24), first.plusHours(1));
        addRepeated("001-000003", 1, FAULT_AT.minusHours(5));
        addRepeated(BIKE, 1, FAULT_AT.minusHours(4));

        runAt(START);
        assertThat(fixture.count("anomaly")).isZero();

        // 장애가 끝난 뒤에 다시 반복 끊김이 되면 센다
        addRepeated("001-000002", 3, FAULT_AT.minusHours(3));
        runAt(START);
        assertThat(fixture.row("SELECT * FROM anomaly")).containsEntry("anomaly_type", "LTE_SHADOW");
    }

    @Test
    @DisplayName("F-RNT-20 한 대가 실패해도 나머지는 LTE 이상을 지정하고, 실패는 주기 작업의 실패로 남긴다")
    void continuesAfterFailure() {
        // 번호가 앞서 먼저 처리되고, 지정 순번이 겹쳐 지정하지 못한다
        WatchSetup.addFleet(fixture.jdbc(), 0, 1, START);
        WatchSetup.breakSeq(fixture.jdbc(), "001-000000", "LTE_FAULT");

        assertThatThrownBy(() -> runAt(FAULT_AT)).isInstanceOf(RuntimeException.class);

        assertThat(fixture.texts("SELECT bike_no FROM usage_restriction WHERE status = 'ACTIVE'"))
                .containsExactly(BIKE);
    }

    private void assertNotRepeated() {
        assertThat(fixture.row("SELECT * FROM usage_restriction WHERE reason_type = 'LTE_FAULT' AND status = 'ACTIVE'"))
                .containsEntry("repeat_station_id", null);
        assertThat(fixture.count("usage_restriction WHERE reason_type = 'COMM_FAULT' AND status = 'ACTIVE'"))
                .isZero();
    }

    private void runAt(OffsetDateTime time) {
        clock.moveTo(time.toZonedDateTime());
        assignLteFaults.execute();
    }

    private void see(String... bikeNos) {
        for (String bikeNo : bikeNos) {
            WatchSetup.see(fixture.jdbc(), bikeNo, OffsetDateTime.ofInstant(clock.instant(), START.getOffset()));
        }
    }

    private void addRepeated(String bikeNo, long setSeq, OffsetDateTime at) {
        addClearedFault(bikeNo, setSeq, at);
        fixture.jdbc()
                .sql("UPDATE usage_restriction SET repeat_station_id = ? WHERE bike_no = ? AND set_seq = ?")
                .params(STATION, bikeNo, setSeq)
                .update();
    }

    /** 지정하고 10분 뒤에 풀린 LTE 이상 */
    private void addClearedFault(String bikeNo, long setSeq, OffsetDateTime at) {
        fixture.jdbc()
                .sql("""
                        INSERT INTO usage_restriction
                            (bike_no, reason_type, status, set_seq, clear_seq, applied_seq, occurred_at, requested_at,
                             cleared_at)
                        VALUES (:bikeNo, 'LTE_FAULT', 'CLEARED', :setSeq, :clearSeq, :clearSeq, :at, :at, :clearedAt)
                        """)
                .param("bikeNo", bikeNo)
                .param("setSeq", setSeq)
                .param("clearSeq", setSeq + 1)
                .param("at", at)
                .param("clearedAt", at.plusMinutes(10))
                .update();
        fixture.jdbc().sql("""
                        INSERT INTO restriction_seq (bike_no, reason_type, last_seq) VALUES (:bikeNo, 'LTE_FAULT', :seq)
                        ON CONFLICT (bike_no, reason_type) DO UPDATE SET last_seq = :seq
                        """).param("bikeNo", bikeNo).param("seq", setSeq + 1).update();
    }

    private int availableCount() {
        return (int) fixture.row("SELECT * FROM station_stock").get("available_count");
    }

    private static Timestamp timestamp(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
