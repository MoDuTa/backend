package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.pass.PassRefundResults.completed;
import static com.moduta.billing.application.pass.PassRefundResults.failed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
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

/** 이용권 {@code P-번호}의 환불 시도 {@code RF-번호}를 확인한다. */
@BillingTest
class CheckPassRefundsTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    CheckPassRefunds checkPassRefunds;

    @Autowired
    RefundPass refundPass;

    @Autowired
    ApplyPassRefundResult applyPassRefundResult;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-BIL-21 2단계·D-BIL-67 응답이 없던 환불을 신청 1분 뒤부터 같은 번호와 금액으로 다시 요청하고, 완료를 한 번 반영한다")
    void checksUnanswered() {
        fixture.addPaidPass("P1", "U1", "001", null);
        when(payments.requestRefund(any(), any(), any(), anyInt())).thenReturn(Optional.empty());
        String id = refundPass.execute(RefundPassTest.command("K1", "P1")).getRefundAttemptId();

        clock.advance(Duration.ofSeconds(59));
        checkPassRefunds.execute();
        verify(payments, times(1)).requestRefund(any(), any(), any(), anyInt());

        when(payments.requestRefund(any(), any(), any(), anyInt()))
                .thenReturn(Optional.of(completed(id, "P1", 30_000)));
        clock.advance(Duration.ofSeconds(1));
        checkPassRefunds.execute();
        clock.advance(Duration.ofHours(2));
        checkPassRefunds.execute();

        verify(payments, times(2)).requestRefund(id, "PAY-P1", "ITEM-P1", 30_000);
        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("check_count", 1)
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "REFUNDED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-21 2단계·D-BIL-67 신청의 응답을 만들지 못하고 멈춘 환불도 확인해서 거절되면 시민에게 알린다")
    void alertsRejectionOfUnguided() {
        add("1", "001", 0, START);
        answer("1", Optional.of(failed("RF-1", "P-1")));

        checkPassRefunds.execute();

        assertThat(fixture.row("SELECT * FROM pass_refund")).containsEntry("status", "REJECTED");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "ISSUED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .singleElement()
                .satisfies(alert ->
                        assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_PASS_REFUND_FAILED"));
    }

    @Test
    @DisplayName("F-BIL-21 E1 결과를 모르면 환불 중을 유지하고, 다음 1분 회차에 다시 확인한다")
    void keepsUnconfirmed() {
        add("1", "001", 0, START);
        answer("1", Optional.empty());

        checkPassRefunds.execute();
        checkPassRefunds.execute();
        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("status", "CHECKING")
                .containsEntry("check_count", 1)
                .containsEntry("next_check_at", at(START.plusMinutes(1)));
        clock.advance(Duration.ofMinutes(1));
        checkPassRefunds.execute();

        verify(payments, times(2)).requestRefund("RF-1", "PAY-P-1", "ITEM-P-1", 30_000);
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "REFUNDING");
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"8, 1, 0", "9, 10, 0", "10, 60, 1", "11, 60, 1"})
    @DisplayName("F-BIL-21 4단계·E2 10회까지 1분, 그 뒤 10분, 다음부터 1시간 간격으로 확인하고 10회를 넘으면 ROOT에 알린다")
    void widensInterval(int checked, int nextMinutes, int alerts) {
        add("1", "001", checked, START);
        answer("1", Optional.empty());

        checkPassRefunds.execute();

        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("check_count", checked + 1)
                .containsEntry("next_check_at", at(START.plusMinutes(nextMinutes)));
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(alerts);
    }

    @ParameterizedTest
    @CsvSource({"9, 14, 6, 0", "2, 19, 1, 0", "2, 20, 1, 1"})
    @DisplayName("F-BIL-21 4단계·E2·D-BIL-25 신청한 지 20분이 되는 때를 넘겨 잡지 않고, 20분이 지나면 횟수가 적어도 ROOT에 알린다")
    void alertsByTime(int checked, int elapsedMinutes, int nextMinutes, int alerts) {
        add("1", "001", checked, START);
        jdbc.sql("UPDATE pass_refund SET requested_at = ?")
                .param(START.minusMinutes(elapsedMinutes))
                .update();
        answer("1", Optional.empty());

        checkPassRefunds.execute();

        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("next_check_at", at(START.plusMinutes(nextMinutes)));
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(alerts);
    }

    @Test
    @DisplayName("F-BIL-21 E2 확인이 10회를 넘은 환불은 한 번만 알리고 확인을 계속하며, 확정된 환불은 알리지 않는다")
    void alertsOnce() {
        add("1", "001", 10, START);
        add("2", "001", 10, START);
        answer("1", Optional.empty());
        answer("2", Optional.of(completed("RF-2", "P-2", 30_000)));

        checkPassRefunds.execute();
        clock.advance(Duration.ofHours(1));
        checkPassRefunds.execute();

        verify(payments, times(2)).requestRefund(eq("RF-1"), any(), any(), anyInt());
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_CHECK_OVERDUE");
            assertThat(alert.payload().get("causeId").asString()).isEqualTo("RF-1");
            assertThat(alert.payload().get("businessId").asString()).isEqualTo("RF-1");
            assertThat(alert.payload().get("params")).isEqualTo(JSON.readTree("""
                    {"targetType":"PASS_REFUND","checkCount":11}"""));
        });
    }

    @Test
    @DisplayName("F-BIL-21 4단계 한 건에서 예외가 나도 나머지를 계속하고, 그 건은 뒤로 미뤄 다시 확인하며 되풀이되면 알린다")
    void continuesAfterError() {
        add("1", "001", 10, START.minusMinutes(1));
        add("2", "002", 0, START);
        when(payments.requestRefund(eq("RF-1"), any(), any(), anyInt())).thenThrow(new IllegalStateException("시험"));
        answer("2", Optional.of(completed("RF-2", "P-2", 30_000)));

        checkPassRefunds.execute();

        assertThat(fixture.row("SELECT * FROM pass_refund WHERE refund_attempt_id = 'RF-1'"))
                .containsEntry("status", "CHECKING")
                .containsEntry("next_check_at", at(START.plusHours(1)));
        assertThat(fixture.row("SELECT * FROM pass_refund WHERE refund_attempt_id = 'RF-2'"))
                .containsEntry("status", "COMPLETED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-21 4단계·D-BIL-25 알릴 때가 된 환불을 먼저 보고, 나머지는 지자체별로 번갈아 확인한다")
    void takesTurns() {
        add("1", "001", 0, START.minusMinutes(3));
        add("2", "001", 0, START.minusMinutes(2));
        add("3", "002", 0, START.minusMinutes(1));
        add("4", "001", 10, START);
        add("5", "002", 0, START.plusMinutes(1));

        checkPassRefunds.execute();

        InOrder order = inOrder(payments);
        for (String number : new String[] {"4", "1", "3", "2"}) {
            order.verify(payments).requestRefund(eq("RF-" + number), any(), any(), anyInt());
        }
        verify(payments, never()).requestRefund(eq("RF-5"), any(), any(), anyInt());
    }

    @Test
    @DisplayName("F-BIL-21 E1 응답을 기다리는 동안 이벤트가 먼저 완료를 반영했으면 그 결과를 바꾸지 않는다")
    void keepsEventResult() {
        add("1", "001", 0, START);
        when(payments.requestRefund(any(), any(), any(), anyInt())).thenAnswer(call -> {
            applyPassRefundResult.execute(completed("RF-1", "P-1", 30_000));
            return Optional.of(completed("RF-1", "P-1", 30_000));
        });

        checkPassRefunds.execute();

        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("next_check_at", null);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("F-BIL-21 이미 끝난 환불은 다시 확인하지 않는다")
    void skipsClosed() {
        add("1", "001", 0, START);
        applyPassRefundResult.execute(failed("RF-1", "P-1"));
        clock.advance(Duration.ofHours(2));

        checkPassRefunds.execute();

        verifyNoInteractions(payments);
    }

    private void add(String number, String tenantId, int checkCount, OffsetDateTime nextCheck) {
        fixture.addPaidPass("P-" + number, "U-" + number, tenantId, null);
        fixture.addCheckingRefund("RF-" + number, "P-" + number, checkCount, nextCheck);
    }

    private void answer(String number, Optional<ApplyRefundResultCommand> result) {
        when(payments.requestRefund(eq("RF-" + number), any(), any(), anyInt())).thenReturn(result);
    }

    private static Timestamp at(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
