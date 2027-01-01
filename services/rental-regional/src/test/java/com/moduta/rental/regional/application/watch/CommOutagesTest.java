package com.moduta.rental.regional.application.watch;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** F-RNT-20 1단계 지자체 통신 장애 */
@CopyTest
class CommOutagesTest {

    private static final int SILENT = 100;
    private static final int HEALTHY = 1000;
    private static final OffsetDateTime SILENT_AT = START.minusMinutes(25);

    @Autowired
    AssignLteFaults assignLteFaults;

    @Autowired
    ConvertLostBikes convertLostBikes;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        fixture.setStock(STATION, 400, 1);
    }

    @Test
    @DisplayName("F-RNT-20 1단계, D-RNT-242 통신 장애가 시작되면 가장 늦은 마지막 수신 시각을 남기고 한 번만 알리며, LTE 이상을 지정하지 않는다")
    void startsOnce() {
        fleet(SILENT, 29, SILENT_AT.minusHours(3));
        fleet(SILENT + 29, 1, SILENT_AT);
        fleet(HEALTHY, 270, START);

        assignLteFaults.execute();
        convertLostBikes.execute();
        clock.advance(Duration.ofMinutes(5));
        seeHealthy();
        assignLteFaults.execute();

        assertThat(fixture.row("SELECT * FROM comm_outage"))
                .containsEntry("started_at", timestamp(SILENT_AT))
                .containsEntry("ended_at", null)
                .containsEntry("lost_bike_count", 30);
        assertThat(fixture.count("usage_restriction")).isZero();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-07"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.messageKey()).isEqualTo("001");
                    assertThat(event.payload()).isEqualTo(json("""
                            {"alertType":"COMM_OUTAGE","targetTenantId":"001",
                             "targetRoles":["TENANT_MASTER","TENANT_GENERAL"],
                             "occurredAt":"2026-12-24T09:00:00+09:00","validUntil":"2026-12-25T09:00:00+09:00",
                             "priority":"NORMAL","causeId":"001:2026-12-24T08:35:00+09:00","businessId":"1",
                             "params":{"startedAt":"2026-12-24T08:35:00+09:00","lostBikeCount":30}}
                            """));
                });
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.payload().get("alertType").asString()).isEqualTo("RNT_COMM_OUTAGE");
                    assertThat(event.payload().get("causeId").asString())
                            .isEqualTo("RNT_COMM_OUTAGE:001:2026-12-24T08:35:00+09:00");
                    assertThat(event.payload().get("businessId").asString()).isEqualTo("1");
                });
        assertThat(fixture.row("SELECT * FROM notice_sent")).containsEntry("rental_id", null);
    }

    @ParameterizedTest(name = "끊긴 {0}대, 정상 {1}대")
    @CsvSource({"29, 0", "30, 271"})
    @DisplayName("F-RNT-20 1단계 끊긴 자전거가 30대보다 적거나 10%보다 적으면 통신 장애가 아니고 LTE 이상을 지정한다")
    void ignoresSmallSilence(int silent, int healthy) {
        fleet(SILENT, silent, SILENT_AT);
        fleet(HEALTHY, healthy, START);

        assignLteFaults.execute();

        assertThat(fixture.count("comm_outage")).isZero();
        assertThat(fixture.count("usage_restriction WHERE reason_type = 'LTE_FAULT'"))
                .isEqualTo(silent);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNPLACED", "IN_TRANSIT", "IN_REPAIR", "UNRECOVERED"})
    @DisplayName("F-RNT-20, D-RNT-242 미배치, 운송 중, 정비 중, 미회수 자전거는 통신 장애의 비율을 셀 때 뺀다")
    void excludesUnwatched(String status) {
        fleet(SILENT, 30, SILENT_AT);
        fixture.jdbc().sql("""
                        UPDATE bike_usage SET usage_status = :status, current_station_id = NULL,
                            unrecovered_reason = CASE WHEN :status = 'UNRECOVERED' THEN 'THEFT' END
                        WHERE bike_no = '001-000100'
                        """).param("status", status).update();

        assignLteFaults.execute();

        assertThat(fixture.count("comm_outage")).isZero();
    }

    @Test
    @DisplayName("F-RNT-20 1단계 끊긴 자전거가 5% 아래로 내려가야 통신 장애가 끝나고, 그때부터 LTE 이상을 다시 지정한다")
    void endsBelowFivePercent() {
        fleet(SILENT, 40, SILENT_AT);
        assignLteFaults.execute();

        clock.advance(Duration.ofMinutes(5));
        see("bike_no >= '001-000102'", START.plusMinutes(5));
        assignLteFaults.execute();
        assertThat(fixture.row("SELECT * FROM comm_outage")).containsEntry("ended_at", null);
        assertThat(fixture.count("usage_restriction")).isZero();

        see("bike_no = '001-000101'", START.plusMinutes(5));
        assignLteFaults.execute();
        assertThat(fixture.row("SELECT * FROM comm_outage")).containsEntry("ended_at", timestamp(START.plusMinutes(5)));
        assertThat(fixture.texts("SELECT bike_no FROM usage_restriction")).containsExactly("001-000100");
    }

    @Test
    @DisplayName("F-RNT-20 1단계, D-RNT-242 rental이 오래 멈췄다 켜져도 대기 자전거를 분실로 바꾸지 않고, 멈춘 시간은 신호 끊김 기준에서 뺀다")
    void survivesLongStop() {
        fleet(SILENT, 40, START.minusHours(30));

        // 1분 작업이 5분 작업보다 먼저 돌아도 장애를 먼저 판정한다
        convertLostBikes.execute();
        assertThat(lostCount()).isZero();

        clock.advance(Duration.ofMinutes(10));
        see("bike_no > '001-000100'", START.plusMinutes(10));
        convertLostBikes.execute();
        assertThat(fixture.row("SELECT * FROM comm_outage"))
                .containsEntry("started_at", timestamp(START.minusHours(30)))
                .containsEntry("ended_at", timestamp(START.plusMinutes(10)));
        assertThat(lostCount()).isZero();

        // 장애가 끝난 뒤로 24시간이 지나야 아직 보고하지 않은 자전거를 분실로 본다
        moveKeepingOthers(START.plusMinutes(10).plusHours(24).minusSeconds(1));
        assertThat(lostCount()).isZero();
        moveKeepingOthers(START.plusMinutes(10).plusHours(24));
        assertThat(fixture.texts("SELECT bike_no FROM bike_usage WHERE lost_cause = 'AUTO'"))
                .containsExactly("001-000100");
    }

    @Test
    @DisplayName("F-RNT-20 1단계, D-RNT-242 직전 장애가 끝난 뒤로 보고가 없던 자전거들이면 새 장애는 그 끝난 시각에 시작해 두 기간이 겹치지 않는다")
    void startsAfterPreviousEnd() {
        fleet(SILENT, 30, START.minusHours(5));
        WatchSetup.addOutage(fixture.jdbc(), START.minusHours(5), START.minusHours(2));

        assignLteFaults.execute();

        assertThat(fixture.row("SELECT * FROM comm_outage WHERE ended_at IS NULL"))
                .containsEntry("started_at", timestamp(START.minusHours(2)));
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-20 1단계, D-RNT-140 두 pod와 두 주기 작업이 함께 판정해도 장애와 알림은 하나다")
    void startsOnceTogether() {
        fleet(SILENT, 30, SILENT_AT);

        var outcomes = ConcurrentCalls.together(
                () -> {
                    assignLteFaults.execute();
                    return true;
                },
                () -> {
                    convertLostBikes.execute();
                    return true;
                });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.count("comm_outage")).isOne();
        assertThat(fixture.count("usage_restriction")).isZero();
        assertThat(OutboxEvents.all(fixture.jdbc()))
                .extracting(OutboxEvents.Saved::eventType)
                .containsExactlyInAnyOrder("EV-RNT-07", "EV-COM-01");
    }

    private void fleet(int from, int count, OffsetDateTime seenAt) {
        WatchSetup.addFleet(fixture.jdbc(), from, count, seenAt);
    }

    private void seeHealthy() {
        see("bike_no >= '001-001000'", OffsetDateTime.ofInstant(clock.instant(), START.getOffset()));
    }

    private void see(String condition, OffsetDateTime seenAt) {
        WatchSetup.seeAll(fixture.jdbc(), condition, seenAt);
    }

    private void moveKeepingOthers(OffsetDateTime time) {
        clock.moveTo(time.toZonedDateTime());
        see("bike_no > '001-000100'", time);
        convertLostBikes.execute();
    }

    private int lostCount() {
        return fixture.count("bike_usage WHERE usage_status = 'UNRECOVERED'");
    }

    private static Timestamp timestamp(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
