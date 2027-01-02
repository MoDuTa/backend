package com.moduta.rental.regional.application.ride;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** F-RNT-18. 09:00에 빌려 10:00이 반납 예정이고 14:00이 도난 전환 예정이다. 과금 단위 5분, 단가 200원, 유예 5분이다. */
@RentTest
class ConvertOverdueRentalsTest {

    private static final OffsetDateTime DUE = START.plusHours(1);
    private static final OffsetDateTime THEFT_AT = DUE.plusHours(4);
    private static final int FOUR_HOURS_FEE = 9_600;

    @Autowired
    ConvertOverdueRentals convertOverdueRentals;

    @Autowired
    RentScenario rents;

    @Autowired
    RideScenario rides;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;
    String id;

    @BeforeEach
    void ride() {
        device = rents.prepare();
        id = rides.ride(device);
    }

    // ---- 기본 흐름

    @Test
    @DisplayName("F-RNT-18 1단계 반납 예정 15분 전이 되면 한 번만 알린다")
    void noticesDueSoon() {
        runAt(DUE.minusMinutes(15).minusSeconds(1));
        assertThat(rides.alerts()).isEmpty();

        runAt(DUE.minusMinutes(15));
        runAt(DUE.minusMinutes(14));

        JsonNode notice = onlyNotice("DUE_SOON", "2026-12-24T10:00:00+09:00");
        assertThat(notice.get("params").get("dueAt").asString()).isEqualTo("2026-12-24T10:00:00+09:00");
        assertThat(rides.rental(id)).containsEntry("status", "RIDING");
    }

    @Test
    @DisplayName("F-RNT-18 2단계 반납 예정 시각이 되면 연체로 바꾸고 도난 전환 예정 시각과 함께 한 번만 알린다")
    void startsOverdue() {
        runAt(DUE);
        runAt(DUE.plusMinutes(1));

        assertThat(rides.rental(id)).containsEntry("status", "OVERDUE").containsEntry("ended_at", null);
        assertThat(rides.usage()).containsEntry("usage_status", "RIDING").containsEntry("rental_id", id);
        JsonNode notice = onlyNotice("OVERDUE_STARTED", "2026-12-24T14:00:00+09:00");
        assertThat(notice.get("params").get("dueAt").asString()).isEqualTo("2026-12-24T10:00:00+09:00");
        assertThat(notice.get("params").get("theftConvertAt").asString()).isEqualTo("2026-12-24T14:00:00+09:00");
    }

    @Test
    @DisplayName("F-RNT-18 2단계, D-RNT-236 도난 보류 중에 연체가 되면 도난 전환 예정 시각을 비워 알린다")
    void hidesTheftTimeWhileHeld() {
        holdTheft(true);

        runAt(DUE);

        assertThat(rides.rental(id)).containsEntry("status", "OVERDUE");
        JsonNode notice = onlyNotice("OVERDUE_STARTED", "2026-12-24T14:00:00+09:00");
        assertThat(notice.get("params").has("theftConvertAt")).isTrue();
        assertThat(notice.get("params").get("theftConvertAt").isNull()).isTrue();
    }

    @Test
    @DisplayName("F-RNT-18 3단계 도난 전환 30분 전이 되면 한 번만 알린다")
    void noticesTheftSoon() {
        runAt(DUE);
        rides.clearEvents();

        runAt(THEFT_AT.minusMinutes(30).minusSeconds(1));
        assertThat(rides.alerts()).isEmpty();

        runAt(THEFT_AT.minusMinutes(30));
        runAt(THEFT_AT.minusMinutes(29));

        JsonNode notice = onlyNotice("THEFT_SOON", "2026-12-24T14:00:00+09:00");
        assertThat(notice.get("params").get("theftConvertAt").asString()).isEqualTo("2026-12-24T14:00:00+09:00");
    }

    @Test
    @DisplayName("F-RNT-18 4단계, D-RNT-252 도난 기준이 되면 대여 종료, 자전거 미회수, 점검 지정, 요금, 이벤트, 신고 마감까지 유효한 알림을 함께 남긴다")
    void convertsToTheft() {
        runAt(DUE);
        rides.clearEvents();
        runAt(THEFT_AT.minusSeconds(1));
        assertThat(rides.rental(id)).containsEntry("status", "OVERDUE");
        rides.clearEvents();

        runAt(THEFT_AT);
        runAt(THEFT_AT.plusMinutes(1));

        assertThat(rides.rental(id))
                .containsEntry("status", "ENDED")
                .containsEntry("end_reason", "THEFT_CONVERTED")
                .containsEntry("ended_at", timestamp(THEFT_AT))
                .containsEntry("theft_converted_at", timestamp(THEFT_AT))
                .containsEntry("return_station_id", null)
                .containsEntry("is_late_return", true)
                .containsEntry("fee_revision", 1);
        assertThat(rides.usage())
                .containsEntry("usage_status", "UNRECOVERED")
                .containsEntry("unrecovered_reason", "THEFT")
                .containsEntry("rental_id", null)
                .containsEntry("current_station_id", null)
                .containsEntry("state_changed_at", timestamp(THEFT_AT));
        assertThat(fixture.texts("SELECT concat_ws(':', to_status, cause_type, cause_id) FROM bike_usage_history"
                        + " ORDER BY changed_at DESC LIMIT 1"))
                .containsExactly("UNRECOVERED:THEFT_CONVERTED:" + id);
        assertThat(fixture.restriction(BIKE, 1))
                .containsEntry("reason_type", "UNRECOVERED")
                .containsEntry("basis_id", id)
                .containsEntry("status", "ACTIVE");

        JsonNode fee = only("EV-RNT-02");
        assertThat(fee.get("amount").asInt()).isEqualTo(FOUR_HOURS_FEE);
        JsonNode ended = only("EV-RNT-03");
        assertThat(ended.get("endReason").asString()).isEqualTo("THEFT_CONVERTED");
        assertThat(ended.get("endedAt").asString()).isEqualTo("2026-12-24T14:00:00+09:00");
        assertThat(ended.get("returnStationId").isNull()).isTrue();
        assertThat(only("EV-RNT-11").get("releaseReason").asString()).isEqualTo("RENTAL_ENDED");
        JsonNode restriction = only("EV-RNT-10");
        assertThat(restriction.get("bikeNo").asString()).isEqualTo(BIKE);
        assertThat(restriction.get("basisId").asString()).isEqualTo(id);
        // 대여 중이던 자전거는 어느 대여소의 재고에도 없다
        assertThat(rides.payloads("EV-RNT-05")).isEmpty();
        JsonNode notice = onlyNotice("THEFT_CONVERTED", "2026-12-31T14:00:00+09:00");
        assertThat(notice.get("params").get("endedAt").asString()).isEqualTo("2026-12-24T14:00:00+09:00");
        assertThat(notice.get("params").get("feeAmount").asInt()).isEqualTo(FOUR_HOURS_FEE);
        assertThat(notice.get("params").get("reportableUntil").asString()).isEqualTo("2026-12-31T14:00:00+09:00");
    }

    @Test
    @DisplayName("F-RNT-18 4단계 임시잠금한 채 도난 기준이 지난 자전거도 미회수로 바꾼다")
    void convertsTempLocked() {
        rides.send(device, rides.lockedElsewhere(2, id));
        assertThat(rides.usage()).containsEntry("usage_status", "TEMP_LOCKED");

        runAt(DUE);
        runAt(THEFT_AT);

        assertThat(rides.rental(id)).containsEntry("end_reason", "THEFT_CONVERTED");
        assertThat(rides.usage())
                .containsEntry("usage_status", "UNRECOVERED")
                .containsEntry("unrecovered_reason", "THEFT")
                .containsEntry("rental_id", null);
    }

    @Test
    @DisplayName("F-RNT-18 5단계 전환 전에 잠근 기록이 전환 뒤에 오면 반납으로 바꾸고 요금을 줄인다")
    void correctsLateLock() {
        runAt(DUE);
        clock.moveTo(THEFT_AT.minusSeconds(10).toZonedDateTime());
        TestEvent locked = rides.locked(2, id);
        runAt(THEFT_AT);

        rides.send(device, locked);

        assertThat(rides.rental(id))
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("ended_at", timestamp(THEFT_AT.minusSeconds(10)))
                .containsEntry("fee_revision", 2);
        assertThat(rides.usage()).containsEntry("usage_status", "IDLE");
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "CLEARED");
    }

    // ---- 보류, 멈춤, 반납

    @Test
    @DisplayName("F-RNT-18 3·4단계, D-RNT-182·252 도난 보류 중에는 알리지도 전환하지도 않고, 풀린 뒤 전환해도 요금은 도난 기준까지다")
    void waitsForHold() {
        runAt(DUE);
        rides.clearEvents();
        holdTheft(true);

        runAt(THEFT_AT.minusMinutes(30));
        runAt(THEFT_AT.plusHours(1));
        assertThat(rides.rental(id)).containsEntry("status", "OVERDUE");
        assertThat(rides.alerts()).isEmpty();

        holdTheft(false);
        runAt(THEFT_AT.plusHours(2));

        assertThat(rides.rental(id))
                .containsEntry("end_reason", "THEFT_CONVERTED")
                .containsEntry("ended_at", timestamp(THEFT_AT.plusHours(2)));
        assertThat(only("EV-RNT-02").get("amount").asInt()).isEqualTo(FOUR_HOURS_FEE);
        // 신고 기간은 도난 기준이 아니라 실제로 전환한 때부터 센다
        JsonNode notice = onlyNotice("THEFT_CONVERTED", "2026-12-31T16:00:00+09:00");
        assertThat(notice.get("params").get("reportableUntil").asString()).isEqualTo("2026-12-31T16:00:00+09:00");
    }

    @Test
    @DisplayName("F-RNT-18 멈췄다 다시 돌면 연체와 도난 전환을 한 회차에 이어서 하고 유효 시각이 지난 알림은 보내지 않는다")
    void catchesUp() {
        runAt(THEFT_AT.plusHours(1));

        assertThat(rides.rental(id))
                .containsEntry("status", "ENDED")
                .containsEntry("end_reason", "THEFT_CONVERTED")
                .containsEntry("ended_at", timestamp(THEFT_AT.plusHours(1)));
        assertThat(rides.alerts()).containsExactly("THEFT_CONVERTED");
    }

    @Test
    @DisplayName("F-RNT-18 E1 먼저 반납한 대여는 알리지도 바꾸지도 않는다")
    void leavesReturned() {
        clock.advance(Duration.ofMinutes(30));
        rides.send(device, rides.locked(2, id));
        rides.clearEvents();

        runAt(DUE.minusMinutes(10));
        runAt(THEFT_AT.plusHours(1));

        assertThat(rides.rental(id)).containsEntry("end_reason", "RETURNED");
        assertThat(fixture.count("outbox_event")).isZero();
    }

    // ---- 요금 항목이 없는 대여, 탈퇴한 회원

    @Test
    @DisplayName("F-RNT-18, D-RNT-237 고정한 요금 항목이 없으면 지금 정책의 도난 기준으로 전환하고 요금은 미확정으로 남긴다")
    void usesCurrentPolicyWithoutFeeItems() {
        dropFeeItems();
        runAt(DUE);
        assertThat(onlyNotice("OVERDUE_STARTED", "2026-12-24T14:00:00+09:00")
                        .get("params")
                        .get("theftConvertAt")
                        .asString())
                .isEqualTo("2026-12-24T14:00:00+09:00");
        rides.clearEvents();
        runAt(THEFT_AT.minusSeconds(1));
        assertThat(rides.rental(id)).containsEntry("status", "OVERDUE");
        rides.clearEvents();

        runAt(THEFT_AT);

        assertThat(rides.rental(id))
                .containsEntry("end_reason", "THEFT_CONVERTED")
                .containsEntry("is_fee_pending", true)
                .containsEntry("fee_revision", 0);
        assertThat(rides.payloads("EV-RNT-02")).isEmpty();
        assertThat(rides.anomalies()).containsExactly("NO_FEE_ITEMS");
        JsonNode params =
                onlyNotice("THEFT_CONVERTED", "2026-12-31T14:00:00+09:00").get("params");
        assertThat(params.has("feeAmount")).isTrue();
        assertThat(params.get("feeAmount").isNull()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELETE FROM policy_copy", "UPDATE policy_copy SET theft_hours = NULL"})
    @DisplayName("F-RNT-18, D-RNT-237 요금 항목도 지금 정책의 도난 기준도 없으면 연체로만 바꾼다")
    void onlyMarksOverdueWithoutTheftHours(String dropTheftHours) {
        dropFeeItems();
        fixture.jdbc().sql(dropTheftHours).update();

        runAt(DUE);
        runAt(THEFT_AT.plusDays(1));

        assertThat(rides.rental(id)).containsEntry("status", "OVERDUE");
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-RNT-18, D-RNT-184 탈퇴가 확정된 대여는 이용자에게 알리지 않고 전환한다")
    void convertsWithdrawn() {
        fixture.jdbc().sql("UPDATE rental SET user_id = NULL").update();
        fixture.jdbc().sql("UPDATE rent_request SET user_id = NULL").update();

        runAt(DUE.minusMinutes(15));
        runAt(DUE);
        runAt(THEFT_AT.minusMinutes(30));
        runAt(THEFT_AT);

        assertThat(rides.rental(id)).containsEntry("end_reason", "THEFT_CONVERTED");
        assertThat(rides.usage()).containsEntry("usage_status", "UNRECOVERED");
        assertThat(only("EV-RNT-02").get("userId").isNull()).isTrue();
        assertThat(rides.alerts()).isEmpty();
        assertThat(rides.payloads("EV-RNT-03")).isEmpty();
        assertThat(rides.payloads("EV-RNT-11")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-18 한 대여의 전환이 실패해도 나머지는 전환하고, 실패는 주기 작업의 실패로 남긴다")
    void continuesAfterFailure() {
        String broken = "001-0193d4e7-0000-7fa4-a501-f4c7b1632001";
        // 사본에 없는 자전거라 전환하지 못한다. 반납 예정이 더 일러 먼저 처리된다
        fixture.addRental(broken, "001-000002", null, "OVERDUE");
        fixture.jdbc()
                .sql("UPDATE rental SET due_at = ? WHERE rental_id = ?")
                .params(DUE.minusMinutes(30), broken)
                .update();

        clock.moveTo(THEFT_AT.toZonedDateTime());
        assertThatThrownBy(() -> convertOverdueRentals.execute()).isInstanceOf(RuntimeException.class);

        assertThat(rides.rental(broken)).containsEntry("status", "OVERDUE");
        assertThat(rides.rental(id)).containsEntry("end_reason", "THEFT_CONVERTED");
        assertThat(fixture.row("SELECT * FROM station_stock WHERE station_id = '%s'".formatted(STATION)))
                .containsEntry("available_count", 0);
    }

    private void runAt(OffsetDateTime time) {
        clock.moveTo(time.toZonedDateTime());
        convertOverdueRentals.execute();
    }

    private void holdTheft(boolean isHeld) {
        fixture.jdbc()
                .sql("UPDATE rental SET is_theft_hold = ? WHERE rental_id = ?")
                .params(isHeld, id)
                .update();
    }

    /** 선점할 때의 정책 버전을 알지 못해 요금 항목을 고정하지 못한 대여 */
    private void dropFeeItems() {
        fixture.jdbc().sql("""
                        UPDATE rental SET policy_version = NULL, charge_unit_minutes = NULL, unit_fee = NULL,
                            grace_minutes = NULL, fee_cap = NULL, theft_hours = NULL
                        """).update();
    }

    /** 하나만 보낸 알림. 이 대여의 이용자에게 가고 원인 번호의 차수는 1이다. */
    private JsonNode onlyNotice(String alertType, String validUntil) {
        assertThat(rides.alerts()).containsExactly(alertType);
        JsonNode notice = only("EV-RNT-07");
        assertThat(notice.get("causeId").asString()).isEqualTo(id + ":" + alertType + ":1");
        assertThat(notice.get("targetUserId").asString()).isEqualTo(USER);
        assertThat(notice.get("priority").asString()).isEqualTo("NORMAL");
        assertThat(notice.get("validUntil").asString()).isEqualTo(validUntil);
        return notice;
    }

    private JsonNode only(String eventType) {
        assertThat(rides.payloads(eventType)).hasSize(1);
        return rides.payloads(eventType).getFirst();
    }

    private static Timestamp timestamp(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
