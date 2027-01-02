package com.moduta.billing.application.charge;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.charge.ApplyChargeTest.charge;
import static com.moduta.billing.application.charge.CorrectChargeTest.correction;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.arrears.ApplyArrearsPaymentResult;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 두 pod에 함께 온 정정, 결제 결과, 환불 결과 */
@BillingTest
class CorrectChargeConcurrencyTest {

    @Autowired
    ApplyCharge applyCharge;

    @Autowired
    ApplyArrearsPaymentResult applyArrearsPaymentResult;

    @Autowired
    ApplyDiffRefundResult applyDiffRefundResult;

    @Autowired
    CheckDiffRefunds checkDiffRefunds;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    private String arrearsId = "";

    @BeforeEach
    void chargeTheft() {
        fixture.addPass("P1", "U1", "001");
        applyCharge.execute(charge("R1", 1, 30_000).endReason("THEFT_CONVERTED").build());
        jdbc.sql("DELETE FROM outbox_event").update();
        arrearsId = fixture.texts("SELECT arrears_id FROM arrears").getFirst();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-12 2단계 같은 정정이 함께 와도 한 번만 반영하고 둘 다 결과를 답한다")
    void correctsOnce() {
        succeeds(ConcurrentCalls.twice(call(this::correct)));

        assertThat(fixture.count("charge_correction")).isOne();
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("status", "CANCELED");
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(2);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-12 E1·F-BIL-18 4단계 정정과 납부 성공이 함께 와도 순서와 관계없이 차액을 한 번 돌려준다")
    void refundsWithPayment() {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", false, arrearsId);

        succeeds(ConcurrentCalls.together(call(this::correct), call(this::succeed)));

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "PAID")
                .containsEntry("amount", 0)
                .containsEntry("refund_requested_total", 30_000);
        assertThat(fixture.row("SELECT * FROM diff_refund")).containsEntry("amount", 30_000);
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 3단계 두 pod가 함께 확인해도 한 시도는 한 번만 요청한다")
    void requestsOnce() {
        fixture.addArrears("A1", "U2", "001", 3_000);
        fixture.addDiffRefund("A1", "WAITING", 0, START);
        when(payments.requestRefund(any(), any(), any(), anyInt()))
                .thenReturn(Optional.of(CheckDiffRefundsTest.completed("A1")));

        succeeds(ConcurrentCalls.twice(call(checkDiffRefunds::execute)));

        verify(payments, times(1)).requestRefund(any(), any(), any(), anyInt());
        assertThat(fixture.row("SELECT * FROM diff_refund")).containsEntry("status", "COMPLETED");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-19·D-BIL-45 요청의 응답과 완료 이벤트가 함께 와도 돌려준 금액을 한 번만 더하고 한 번 알린다")
    void completesOnce() {
        fixture.addArrears("A1", "U2", "001", 3_000);
        fixture.addDiffRefund("A1", "REQUESTED", 0, START);

        succeeds(
                ConcurrentCalls.twice(call(() -> applyDiffRefundResult.execute(CheckDiffRefundsTest.completed("A1")))));

        assertThat(fixture.row("SELECT * FROM arrears WHERE arrears_id = 'A1'")).containsEntry("refunded_total", 100);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
        assertThat(fixture.count("ops_case")).isZero();
    }

    private void correct() {
        applyCharge.execute(correction(2, 0).build());
    }

    private void succeed() {
        applyArrearsPaymentResult.execute(ApplyPaymentResultCommand.of(
                "PAY-1",
                "Q1",
                "U1",
                "001",
                "SUCCEEDED",
                START,
                List.of(new ApplyPaymentResultCommand.Item("ITEM-1", "ARREARS", arrearsId, 30_000))));
    }

    private static Callable<Boolean> call(Runnable work) {
        return () -> {
            work.run();
            return true;
        };
    }

    private static void succeeds(List<Outcome<Boolean>> outcomes) {
        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
    }
}
