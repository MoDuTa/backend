package com.moduta.billing.application.charge;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

@BillingTest
class CheckDiffRefundsTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    CheckDiffRefunds checkDiffRefunds;

    @Autowired
    ApplyDiffRefundResult applyDiffRefundResult;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-BIL-21 3단계 환불 대기 기록을 읽어 저장한 결제 항목과 차액으로 요청하고, 바로 완료된 결과를 반영한다")
    void requestsAndCompletes() {
        add("A1", "U1", "001", "WAITING", 0, START);
        answer("A1", Optional.of(completed("A1")));

        checkDiffRefunds.execute();
        checkDiffRefunds.execute();

        verify(payments, times(1)).requestRefund("A1:2:1", "PAY-A1", "ITEM-A1", 100);
        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("requested_at", at(START))
                .containsEntry("check_count", 0)
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "REFUNDED");
    }

    @Test
    @DisplayName("F-BIL-21 3단계·F-BIL-19 3단계 payment가 환불하지 않는다고 답하면 수동 확인으로 남기고 더 요청하지 않는다")
    void fails() {
        add("A1", "U1", "001", "WAITING", 0, START);
        answer(
                "A1",
                Optional.of(ApplyRefundResultCommand.of(
                        "A1:2:1", "PAY-A1", "ITEM-A1", null, null, Failed.rejected("PAY_REFUND_EXCEEDS_BALANCE"))));

        checkDiffRefunds.execute();
        clock.advance(Duration.ofHours(2));
        checkDiffRefunds.execute();

        verify(payments, times(1)).requestRefund(any(), any(), any(), anyInt());
        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "FAILED")
                .containsEntry("payment_refund_id", null)
                .containsEntry("fail_reason", "PAY_REFUND_EXCEEDS_BALANCE");
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("case_type", "DIFF_REFUND_FAILED");
    }

    @Test
    @DisplayName("F-BIL-21 E1 결과를 모르면 상태를 유지하고, 1분 뒤 같은 번호와 금액으로 다시 요청한다")
    void keepsUnconfirmed() {
        add("A1", "U1", "001", "WAITING", 0, START);
        answer("A1", Optional.empty());

        checkDiffRefunds.execute();
        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "REQUESTED")
                .containsEntry("check_count", 0)
                .containsEntry("next_check_at", at(START.plusMinutes(1)));
        checkDiffRefunds.execute();
        clock.advance(Duration.ofMinutes(1));
        checkDiffRefunds.execute();

        verify(payments, times(2)).requestRefund("A1:2:1", "PAY-A1", "ITEM-A1", 100);
        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "REQUESTED")
                .containsEntry("requested_at", at(START))
                .containsEntry("check_count", 1);
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-21 4단계 회차 안에서 늦게 요청한 건도 다음 1분 회차가 빠뜨리지 않고 확인한다")
    void checksEveryRound() {
        add("A1", "U1", "001", "WAITING", 0, START);
        add("A2", "U2", "001", "WAITING", 0, START);
        when(payments.requestRefund(any(), any(), any(), anyInt())).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(3));
            return Optional.empty();
        });
        clock.advance(Duration.ofMillis(20));
        checkDiffRefunds.execute();

        clock.moveTo(START.plusMinutes(1).plus(Duration.ofMillis(5)).toZonedDateTime());
        checkDiffRefunds.execute();

        verify(payments, times(2)).requestRefund(eq("A1:2:1"), any(), any(), anyInt());
        verify(payments, times(2)).requestRefund(eq("A2:2:1"), any(), any(), anyInt());
    }

    @ParameterizedTest
    @CsvSource({"8, 1, 0", "9, 10, 0", "10, 60, 1", "11, 60, 1"})
    @DisplayName("F-BIL-21 4단계·E2 10회까지 1분, 그 뒤 10분, 다음부터 1시간 간격으로 확인하고 10회를 넘으면 ROOT에 알린다")
    void widensInterval(int checked, int nextMinutes, int alerts) {
        add("A1", "U1", "001", "REQUESTED", checked, START);
        answer("A1", Optional.empty());

        checkDiffRefunds.execute();

        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("check_count", checked + 1)
                .containsEntry("next_check_at", at(START.plusMinutes(nextMinutes)));
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(alerts);
    }

    @ParameterizedTest
    @CsvSource({"9, 14, 6, 0", "2, 19, 1, 0", "2, 20, 1, 1"})
    @DisplayName("F-BIL-21 4단계·E2·D-BIL-25 처음 요청한 지 20분이 되는 때를 넘겨 잡지 않고, 20분이 지나면 횟수가 적어도 ROOT에 알린다")
    void alertsByTime(int checked, int elapsedMinutes, int nextMinutes, int alerts) {
        add("A1", "U1", "001", "REQUESTED", checked, START);
        jdbc.sql("UPDATE diff_refund SET requested_at = ?")
                .param(START.minusMinutes(elapsedMinutes))
                .update();
        answer("A1", Optional.empty());

        checkDiffRefunds.execute();

        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("next_check_at", at(START.plusMinutes(nextMinutes)));
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(alerts);
    }

    @Test
    @DisplayName("F-BIL-21 E2·D-BIL-25 payment가 응답하지 않아 환불이 한 회차 분량의 4배로 쌓여도 20분에 ROOT에 알린다")
    void alertsInTimeWithBacklog() {
        for (int index = 1; index <= 40; index++) {
            add("A" + index, "U" + index, "001", "WAITING", 0, START);
        }
        // 한 건마다 제한 시간 3초를 다 기다린다. 한 회차에 10건이다
        when(payments.requestRefund(any(), any(), any(), anyInt())).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(3));
            return Optional.empty();
        });

        for (int minute = 0; minute < 20; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkDiffRefunds.execute();
        }
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).isEmpty();

        for (int minute = 20; minute < 24; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkDiffRefunds.execute();
        }
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(40);
    }

    @Test
    @DisplayName("F-BIL-21 4단계·E2 환불이 한 지자체에 몰려 있어도, 요청하지 않은 건과 알릴 때가 된 건을 먼저 확인해 밀리지 않는다")
    void alertsInTimeWithUnevenTenants() {
        for (int index = 1; index <= 80; index++) {
            add("A" + index, "U" + index, index <= 71 ? "001" : "%03d".formatted(index - 70), "WAITING", 0, START);
        }
        when(payments.requestRefund(any(), any(), any(), anyInt())).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(3));
            return Optional.empty();
        });

        for (int minute = 0; minute < 8; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkDiffRefunds.execute();
        }
        assertThat(fixture.count("diff_refund WHERE status = 'WAITING'")).isZero();

        for (int minute = 8; minute < 29; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkDiffRefunds.execute();
        }
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(80);
    }

    @Test
    @DisplayName("F-BIL-21 E2 확인이 10회를 넘은 시도는 한 번만 알리고 확인을 계속하며, 확정된 시도는 알리지 않는다")
    void alertsOnce() {
        add("A1", "U1", "001", "REQUESTED", 10, START);
        add("A2", "U2", "001", "REQUESTED", 10, START);
        answer("A1", Optional.empty());
        answer("A2", Optional.of(completed("A2")));

        checkDiffRefunds.execute();
        clock.advance(Duration.ofHours(1));
        checkDiffRefunds.execute();

        verify(payments, times(2)).requestRefund(eq("A1:2:1"), any(), any(), anyInt());
        // 첫 시도는 실패한 적이 없어 확인 건도 담당자도 없다. 완료된 A2만 시민에게 알린다
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .extracting(alert -> alert.payload().get("alertType").asString())
                .containsExactly("BIL_DIFF_REFUND_COMPLETED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_CHECK_OVERDUE");
            assertThat(alert.payload().get("causeId").asString()).isEqualTo("A1:2:1");
            assertThat(alert.payload().get("businessId").asString()).isEqualTo("A1:2:1");
            assertThat(alert.payload().get("params")).isEqualTo(JSON.readTree("""
                    {"targetType":"DIFF_REFUND","checkCount":11}"""));
        });
    }

    @Test
    @DisplayName("F-BIL-21 4단계 한 건에서 예외가 나도 나머지를 계속하고, 그 건은 뒤로 미뤄 다시 확인하며 되풀이되면 알린다")
    void continuesAfterError() {
        add("A1", "U1", "001", "REQUESTED", 10, START.minusMinutes(1));
        add("A2", "U2", "002", "WAITING", 0, START);
        when(payments.requestRefund(eq("A1:2:1"), any(), any(), anyInt())).thenThrow(new IllegalStateException("시험"));
        answer("A2", Optional.of(completed("A2")));

        checkDiffRefunds.execute();

        assertThat(fixture.row("SELECT * FROM diff_refund WHERE rental_id = 'A1'"))
                .containsEntry("status", "REQUESTED")
                .containsEntry("next_check_at", at(START.plusHours(1)));
        assertThat(fixture.row("SELECT * FROM diff_refund WHERE rental_id = 'A2'"))
                .containsEntry("status", "COMPLETED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-21 4단계·D-BIL-25 한 지자체에 몰려 있어도 지자체별로 번갈아 확인한다")
    void takesTurns() {
        add("A1", "U1", "001", "WAITING", 0, START.minusMinutes(3));
        add("A2", "U2", "001", "WAITING", 0, START.minusMinutes(2));
        add("A3", "U3", "002", "WAITING", 0, START.minusMinutes(1));
        add("A4", "U4", "002", "WAITING", 0, START.plusMinutes(1));

        checkDiffRefunds.execute();

        InOrder order = inOrder(payments);
        for (String rentalId : new String[] {"A1", "A3", "A2"}) {
            order.verify(payments).requestRefund(eq(rentalId + ":2:1"), any(), any(), anyInt());
        }
        verify(payments, never()).requestRefund(eq("A4:2:1"), any(), any(), anyInt());
    }

    @Test
    @DisplayName("F-BIL-21 4단계 30초가 지나면 새 건을 시작하지 않고 다음 회차가 이어서 확인한다")
    void stopsAtTimeLimit() {
        add("A1", "U1", "001", "WAITING", 0, START.minusMinutes(1));
        add("A2", "U2", "001", "WAITING", 0, START);
        when(payments.requestRefund(eq("A1:2:1"), any(), any(), anyInt())).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(30));
            return Optional.empty();
        });

        checkDiffRefunds.execute();
        verify(payments, never()).requestRefund(eq("A2:2:1"), any(), any(), anyInt());

        checkDiffRefunds.execute();
        verify(payments).requestRefund(eq("A2:2:1"), any(), any(), anyInt());
    }

    @Test
    @DisplayName("F-BIL-21 E1 응답을 기다리는 동안 이벤트가 먼저 완료를 반영했으면 그 결과를 바꾸지 않는다")
    void keepsEventResult() {
        add("A1", "U1", "001", "WAITING", 0, START);
        when(payments.requestRefund(any(), any(), any(), anyInt())).thenAnswer(call -> {
            applyDiffRefundResult.execute(completed("A1"));
            return Optional.of(completed("A1"));
        });

        checkDiffRefunds.execute();

        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("refunded_total", 100);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    private void add(
            String rentalId, String userId, String tenantId, String status, int checkCount, OffsetDateTime nextCheck) {
        fixture.addArrears(rentalId, userId, tenantId, 3_000);
        fixture.addDiffRefund(rentalId, status, checkCount, nextCheck);
    }

    private void answer(String rentalId, Optional<ApplyRefundResultCommand> result) {
        when(payments.requestRefund(eq(rentalId + ":2:1"), any(), any(), anyInt()))
                .thenReturn(result);
    }

    static ApplyRefundResultCommand completed(String rentalId) {
        return ApplyRefundResultCommand.of(
                rentalId + ":2:1",
                "PAY-" + rentalId,
                "ITEM-" + rentalId,
                null,
                null,
                new Completed("REF-" + rentalId, 100, 100, 0, START));
    }

    private static Timestamp at(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
