package com.moduta.rental.regional.application.fee;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.fee.dto.ApplyChargeResultCommand;
import com.moduta.rental.regional.application.port.OpsAlertEventPort;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import com.moduta.rental.regional.domain.rental.ChargeResult;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

@CopyTest
class ReportFeeDelaysTest {

    private static final String RENTAL = "001-R1";
    private static final String OTHER = "001-R2";

    @Autowired
    ReportFeeDelays reportFeeDelays;

    @Autowired
    ApplyChargeResult applyChargeResult;

    @MockitoSpyBean
    AnomalyRepository anomalies;

    @MockitoSpyBean
    OpsAlertEventPort alertEvents;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    FeeRows fees;

    @BeforeEach
    void prepare() {
        fees = new FeeRows(fixture);
    }

    @Test
    @DisplayName("F-RNT-22 E3, D-RNT-85 확정 30분이 지나면 대여마다 이상 건을, ROOT에는 한 건으로 묶어 알린다")
    void reportsDelay() {
        fees.addRental(RENTAL, 1000);
        fees.addRental(OTHER, FeeRows.USER, 0, START.minusMinutes(5));
        fees.addRental("001-R3", FeeRows.USER, 0, START.plusMinutes(25));

        moveAndRun(Duration.ofMinutes(25).minusSeconds(1));
        assertThat(fees.anomalies()).isEmpty();
        assertThat(alerts()).isEmpty();

        moveAndRun(Duration.ofMinutes(30));
        moveAndRun(Duration.ofMinutes(31));

        assertThat(fees.anomalies()).containsExactlyInAnyOrder("FEE_DELAY 001-R1 OPEN", "FEE_DELAY 001-R2 OPEN");
        assertThat(fixture.row("SELECT * FROM anomaly WHERE related_id = '001-R1'"))
                .containsEntry("bike_no", BIKE)
                .containsEntry("dedupe_key", "FEE_DELAY:001-R1:1");
        assertThat(fixture.texts("SELECT evidence->>'confirmedAt' FROM anomaly WHERE related_id = '001-R1'"))
                .containsExactly("2026-12-24T09:00:00+09:00");
        assertThat(alerts()).hasSize(1);
        JsonNode alert = alerts().getFirst();
        assertThat(alert.get("alertType").asString()).isEqualTo("RNT_FEE_APPLY_DELAY");
        assertThat(alert.get("target").asString()).isEqualTo("ROOT");
        assertThat(alert.get("causeId").asString()).isEqualTo("RNT_FEE_APPLY_DELAY:001:2026-12-24T09:30:00+09:00");
        assertThat(alert.get("params").get("pendingCount").asInt()).isEqualTo(2);
        assertThat(alert.get("params").get("oldestConfirmedAt").asString()).isEqualTo("2026-12-24T08:55:00+09:00");
    }

    @Test
    @DisplayName("D-RNT-231 지연이 계속 생겨도 마지막으로 알린 지 1시간이 지나면 그사이 생긴 지연을 모아 다시 알린다")
    void repeatsWhileDelaysContinue() {
        fees.addRental(RENTAL, 1000);
        for (int minute = 40; minute <= 120; minute += 2) {
            fees.addRental("001-N" + minute, FeeRows.USER, 0, START.plusMinutes(minute));
        }

        for (int minute = 30; minute <= 150; minute++) {
            moveAndRun(Duration.ofMinutes(minute));
        }

        assertThat(alerts())
                .extracting(alert -> alert.get("occurredAt").asString())
                .containsExactly("2026-12-24T09:30:00+09:00", "2026-12-24T10:30:00+09:00", "2026-12-24T11:30:00+09:00");
        // 10:30에는 09:00에 하나, 09:40부터 10:20까지 2분마다 하나씩 확정한 대여가 10분을 넘겼다
        assertThat(alerts().get(1).get("params").get("pendingCount").asInt()).isEqualTo(22);
    }

    @Test
    @DisplayName("D-RNT-231 알린 지연이 모두 풀렸어도 1시간 안에는 다시 알리지 않고, 남은 지연은 1시간이 지나 알린다")
    void alertsRemainingAfterAnHour() {
        fees.addRental(RENTAL, 1000);
        fees.addRental(OTHER, FeeRows.USER, 0, START.plusMinutes(10));
        moveAndRun(Duration.ofMinutes(30));
        apply(RENTAL, 1);

        moveAndRun(Duration.ofMinutes(40));
        moveAndRun(Duration.ofMinutes(89));
        assertThat(alerts()).hasSize(1);

        moveAndRun(Duration.ofMinutes(90));
        assertThat(alerts()).hasSize(2);
        assertThat(alerts().getLast().get("params").get("pendingCount").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("D-RNT-231 1시간이 지나도 이미 알린 지연만 남았거나 그사이 생긴 지연이 풀렸으면 다시 알리지 않는다")
    void doesNotRepeatWithoutNewDelay() {
        fees.addRental(RENTAL, 1000);
        fees.addRental(OTHER, FeeRows.USER, 0, START.plusMinutes(10));
        moveAndRun(Duration.ofMinutes(30));
        moveAndRun(Duration.ofMinutes(40));
        apply(OTHER, 1);

        moveAndRun(Duration.ofMinutes(90));
        moveAndRun(Duration.ofHours(24));

        assertThat(alerts()).hasSize(1);
        assertThat(fees.anomalies()).contains("FEE_DELAY 001-R1 OPEN");
    }

    @Test
    @DisplayName("F-RNT-22 E3 열린 이상 건이 있거나 관리자가 닫았으면 다시 만들지 않고, 뒤 차수가 또 늦어지면 새로 남긴다")
    void reportsOncePerRevision() {
        fees.addRental(RENTAL, 1000);
        fees.addRevision(RENTAL, 2, 500, START.plusHours(1));
        moveAndRun(Duration.ofMinutes(30));
        moveAndRun(Duration.ofMinutes(90));
        assertThat(fees.anomalies()).containsExactly("FEE_DELAY 001-R1 OPEN");

        closeByAdmin();
        moveAndRun(Duration.ofMinutes(91));
        moveAndRun(Duration.ofMinutes(92));
        assertThat(fees.anomalies()).containsExactly("FEE_DELAY 001-R1 CLOSED", "FEE_DELAY 001-R1 OPEN");

        closeByAdmin();
        moveAndRun(Duration.ofHours(3));
        assertThat(fees.anomalies()).containsOnly("FEE_DELAY 001-R1 CLOSED").hasSize(2);
    }

    @Test
    @DisplayName("F-RNT-22 E3 반영 전인 차수가 없는데 열려 있는 요금 반영 지연은 스케줄이 닫는다")
    void closesLeftOpen() {
        fees.addRental(RENTAL, 1000);
        fees.addRental(OTHER, 1000);
        moveAndRun(Duration.ofMinutes(30));
        fixture.jdbc().sql("""
                        UPDATE rental_fee SET billing_result = 'APPLIED', result_at = confirmed_at, next_send_at = NULL
                        WHERE rental_id = '001-R1'
                        """).update();

        moveAndRun(Duration.ofMinutes(31));

        assertThat(fees.anomalies()).containsExactlyInAnyOrder("FEE_DELAY 001-R1 CLOSED", "FEE_DELAY 001-R2 OPEN");
        assertThat(fixture.row("SELECT * FROM anomaly WHERE status = 'CLOSED'")).containsEntry("closed_by", "SYSTEM");
    }

    @Test
    @DisplayName("F-RNT-22 E3 10분 지난 대여가 1,000건을 넘는 동안은 ROOT 알림만 보내고, 줄면 30분 지난 것에 이상 건을 남긴다")
    void onlyAlertsWhenFlooded() {
        fees.addMany("001-MANY", 1000, 0, START);
        moveAndRun(Duration.ofMinutes(10));
        assertThat(alerts()).isEmpty();

        fees.addRental(RENTAL, 1000);
        moveAndRun(Duration.ofMinutes(11));
        moveAndRun(Duration.ofMinutes(40));
        assertThat(alerts()).hasSize(1);
        assertThat(alerts().getFirst().get("params").get("pendingCount").asInt())
                .isEqualTo(1001);
        assertThat(fees.anomalies()).isEmpty();

        fixture.jdbc().sql("""
                        UPDATE rental_fee SET billing_result = 'APPLIED', result_at = confirmed_at, next_send_at = NULL
                        WHERE rental_id NOT IN ('001-R1', '001-MANY7')
                        """).update();
        moveAndRun(Duration.ofMinutes(41));
        assertThat(fees.anomalies()).containsExactlyInAnyOrder("FEE_DELAY 001-R1 OPEN", "FEE_DELAY 001-MANY7 OPEN");
        assertThat(alerts()).hasSize(1);
    }

    @Test
    @DisplayName("D-RNT-231 앞선 지연을 알린 지 1시간이 안 됐어도 1,000건을 넘기 시작하면 따로 한 번 알린다")
    void alertsFloodSeparately() {
        fees.addRental(RENTAL, 1000);
        moveAndRun(Duration.ofMinutes(30));
        assertThat(alerts()).hasSize(1);

        fees.addMany("001-MANY", 1000, 0, START.plusMinutes(35));
        moveAndRun(Duration.ofMinutes(45));
        fees.addRental(OTHER, FeeRows.USER, 0, START.plusMinutes(36));
        moveAndRun(Duration.ofMinutes(46));

        assertThat(alerts()).hasSize(2);
        assertThat(alerts().getLast().get("params").get("pendingCount").asInt()).isEqualTo(1001);
    }

    @Test
    @DisplayName("D-RNT-231 1,000건 아래로 줄었다가 1시간 안에 다시 넘으면 같은 알림으로 보고, 더 지나 넘으면 새로 알린다")
    void groupsFloodAlerts() {
        fees.addMany("001-A", 1001, 0, START);
        moveAndRun(Duration.ofMinutes(10));
        assertThat(alerts()).hasSize(1);

        applyAll();
        moveAndRun(Duration.ofMinutes(11));
        fees.addMany("001-B", 1001, 0, START.plusMinutes(30));
        moveAndRun(Duration.ofMinutes(40));
        assertThat(alerts()).hasSize(1);

        applyAll();
        fees.addMany("001-C", 1001, 0, START.plusMinutes(100));
        moveAndRun(Duration.ofMinutes(110));
        assertThat(alerts()).hasSize(2);
        assertThat(fees.anomalies()).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-231 1,000건을 넘는 동안에도 1시간마다 새 지연이 있을 때만 다시 알린다")
    void repeatsWhileFlooded() {
        fees.addMany("001-MANY", 1001, 0, START);
        fees.addRental(RENTAL, FeeRows.USER, 0, START.plusMinutes(15));
        fees.addRental(OTHER, FeeRows.USER, 0, START.plusMinutes(65));
        moveAndRun(Duration.ofMinutes(10));
        moveAndRun(Duration.ofMinutes(69));
        assertThat(alerts()).hasSize(1);

        moveAndRun(Duration.ofMinutes(70));
        assertThat(alerts()).hasSize(2);

        // 다시 알린 뒤에 10분이 지난 대여도 다음 1시간을 기다린다
        moveAndRun(Duration.ofMinutes(75));
        moveAndRun(Duration.ofMinutes(129));
        assertThat(alerts()).hasSize(2);
        moveAndRun(Duration.ofMinutes(130));
        moveAndRun(Duration.ofMinutes(190));
        assertThat(alerts()).hasSize(3);
        assertThat(fees.anomalies()).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-22 E3 한 대여의 이상 건을 남기지 못해도 나머지와 ROOT 알림은 처리하고 다음 회차에 다시 한다")
    void continuesAfterAnomalyFailure() {
        fees.addRental(RENTAL, 1000);
        fees.addRental(OTHER, 1000);
        doThrow(new IllegalStateException("시험"))
                .doCallRealMethod()
                .when(anomalies)
                .insertIfAbsent(argThat(anomaly -> anomaly != null && RENTAL.equals(anomaly.relatedId())));

        clock.advance(Duration.ofMinutes(30));
        assertThatThrownBy(() -> reportFeeDelays.execute()).hasMessage("시험");
        assertThat(fees.anomalies()).containsExactly("FEE_DELAY 001-R2 OPEN");
        assertThat(alerts()).hasSize(1);

        moveAndRun(Duration.ofMinutes(31));
        assertThat(fees.anomalies()).containsExactlyInAnyOrder("FEE_DELAY 001-R1 OPEN", "FEE_DELAY 001-R2 OPEN");
    }

    @Test
    @DisplayName("F-RNT-22 E3 ROOT 알림을 보내지 못해도 이상 건은 남기고, 알림은 다음 회차에 보낸다")
    void retriesAlert() {
        fees.addRental(RENTAL, 1000);
        doThrow(new IllegalStateException("시험"))
                .doCallRealMethod()
                .when(alertEvents)
                .requestFeeApplyDelay(anyInt(), any(), any());

        clock.advance(Duration.ofMinutes(30));
        assertThatThrownBy(() -> reportFeeDelays.execute()).hasMessage("시험");
        assertThat(fees.anomalies()).containsExactly("FEE_DELAY 001-R1 OPEN");
        assertThat(alerts()).isEmpty();

        moveAndRun(Duration.ofMinutes(31));
        assertThat(alerts()).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-22 E3 두 pod가 함께 돌아도 이상 건은 대여마다, ROOT 알림은 한 번만 남긴다")
    void reportsOnce() {
        fees.addRental(RENTAL, 1000);
        fees.addRental(OTHER, 1000);
        clock.advance(Duration.ofMinutes(30));

        var outcomes = ConcurrentCalls.twice(() -> {
            reportFeeDelays.execute();
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fees.anomalies()).containsExactlyInAnyOrder("FEE_DELAY 001-R1 OPEN", "FEE_DELAY 001-R2 OPEN");
        assertThat(alerts()).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-22 E3 결과 반영과 겹쳐도 반영이 끝난 대여에 열린 요금 반영 지연이 남지 않는다")
    void doesNotReportSettled() {
        fees.addRental(RENTAL, 1000);
        clock.advance(Duration.ofMinutes(30));

        var outcomes = ConcurrentCalls.together(
                () -> {
                    reportFeeDelays.execute();
                    return true;
                },
                () -> {
                    apply(RENTAL, 1);
                    return true;
                });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fees.anomalies()).doesNotContain("FEE_DELAY 001-R1 OPEN");
    }

    private void apply(String rentalId, int revision) {
        applyChargeResult.execute(new ApplyChargeResultCommand(rentalId, revision, ChargeResult.APPLIED, null, START));
    }

    private void applyAll() {
        fixture.jdbc()
                .sql("""
                        UPDATE rental_fee SET billing_result = 'APPLIED', result_at = :now, next_send_at = NULL
                        WHERE billing_result IS NULL
                        """)
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .update();
    }

    private void closeByAdmin() {
        fixture.jdbc().sql("""
                        UPDATE anomaly SET status = 'CLOSED', closed_by = 'ADMIN', closed_at = occurred_at
                        WHERE status = 'OPEN'
                        """).update();
    }

    /** @param sinceStart 09:00부터 지난 시간 */
    private void moveAndRun(Duration sinceStart) {
        clock.moveTo(START.plus(sinceStart).toZonedDateTime());
        reportFeeDelays.execute();
    }

    private List<JsonNode> alerts() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01").stream()
                .map(OutboxEvents.Saved::payload)
                .toList();
    }
}
