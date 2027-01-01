package com.moduta.billing.application.charge;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.charge.ApplyChargeTest.charge;
import static com.moduta.billing.application.charge.CorrectChargeTest.correction;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.arrears.ApplyArrearsPaymentResult;
import com.moduta.billing.application.arrears.RequestArrearsPayment;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand.Item;
import com.moduta.billing.application.payment.CheckPayments;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 도난 요금 30,000원의 미납을 결제 요청 Q1로 내는 중에 2,000원으로 정정된 상태에서 시작한다. */
@BillingTest
class ApplyHeldCorrectionsTest {

    @Autowired
    ApplyCharge applyCharge;

    @Autowired
    ApplyArrearsPaymentResult applyArrearsPaymentResult;

    @Autowired
    RequestArrearsPayment requestArrearsPayment;

    @Autowired
    CheckPayments checkPayments;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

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

    @Test
    @DisplayName("F-BIL-18 4단계 결제가 성공하면 납부로 바꾼 뒤 보관한 정정을 반영해 차액 환불을 요청하고, 같은 결과가 다시 와도 한 번이다")
    void refundsAfterSuccess() {
        startPayment("PAY-1");
        applyCharge.execute(correction(2, 2_000).build());
        clock.advance(Duration.ofMinutes(1));

        applyArrearsPaymentResult.execute(closed("SUCCEEDED"));
        applyArrearsPaymentResult.execute(closed("SUCCEEDED"));

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "PAID")
                .containsEntry("paid_amount", 30_000)
                .containsEntry("amount", 2_000)
                .containsEntry("refund_requested_total", 28_000);
        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("payment_item_id", "ITEM-1")
                .containsEntry("amount", 28_000)
                .containsEntry("status", "WAITING");
        assertThat(fixture.row("SELECT * FROM charge_revision WHERE revision = 2"))
                .containsEntry("result", "APPLIED")
                .containsEntry("received_at", Timestamp.from(START.toInstant()))
                .containsEntry(
                        "processed_at", Timestamp.from(START.plusMinutes(1).toInstant()));
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01"))
                .singleElement()
                .satisfies(answer ->
                        assertThat(answer.payload().get("revision").asInt()).isEqualTo(2));
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"SUCCEEDED, PAID, 1", "EXPIRED, UNPAID, 0"})
    @DisplayName("F-BIL-21 1단계·F-BIL-18 4단계 이벤트 없이 주기 확인으로 끝난 납부에서도 보관한 정정을 반영한다")
    void correctsAfterCheck(String outcome, String arrearsStatus, int refunds) {
        startPayment("PAY-1");
        applyCharge.execute(correction(2, 2_000).build());
        when(payments.createForArrears(any(), any(), any(), any())).thenReturn(new PaymentPort.Closed(closed(outcome)));

        checkPayments.execute();

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", arrearsStatus)
                .containsEntry("amount", 2_000);
        assertThat(fixture.row("SELECT * FROM charge_revision WHERE revision = 2"))
                .containsEntry("result", "APPLIED");
        assertThat(fixture.count("diff_refund")).isEqualTo(refunds);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUCCEEDED", "FAILED"})
    @DisplayName("F-BIL-12 E2·F-BIL-18 4단계 결제하는 중에 늘어난 정정을 거절했어도, 결제가 끝나면 앞서 보관한 정정을 반영한다")
    void correctsAfterIncreaseRejected(String outcome) {
        startPayment("PAY-1");
        applyCharge.execute(correction(2, 2_000).endReason("THEFT_CONVERTED").build());
        applyCharge.execute(correction(3, 8_000).build());

        applyArrearsPaymentResult.execute(closed(outcome));

        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 2_000);
        assertThat(fixture.row("SELECT * FROM rental_charge"))
                .containsEntry("applied_revision", 2L)
                .containsEntry("amount", 2_000);
        assertThat(fixture.texts("SELECT revision || '=' || result FROM charge_revision ORDER BY revision"))
                .containsExactly("1=APPLIED", "2=APPLIED", "3=REJECTED");
    }

    @ParameterizedTest
    @CsvSource({"FAILED, 2000, UNPAID, 1", "CANCELED, 0, CANCELED, 0", "EXPIRED, 30000, UNPAID, 1"})
    @DisplayName("F-BIL-18 4단계 결제가 성립하지 않으면 납부 전 정정으로 반영하고, 0원이 되면 대여 제한도 푼다")
    void correctsAfterFailure(String outcome, int amount, String arrearsStatus, int unpaidCount) {
        startPayment("PAY-1");
        applyCharge.execute(correction(2, amount).build());

        applyArrearsPaymentResult.execute(closed(outcome));

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", arrearsStatus)
                .containsEntry("amount", amount)
                .containsEntry("active_request_id", null);
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", unpaidCount);
        assertThat(fixture.count("diff_refund")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-06 E3·F-BIL-18 4단계 결제 생성이 거절돼 끝나도 보관한 정정을 반영한다")
    void correctsAfterRejection() {
        startPayment(null);
        applyCharge.execute(correction(2, 2_000).build());
        when(payments.createForArrears(any(), any(), any(), any())).thenReturn(new PaymentPort.Rejected());

        requestArrearsPayment.execute("Q1");

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "UNPAID")
                .containsEntry("amount", 2_000)
                .containsEntry("active_request_id", null);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUCCEEDED", "FAILED"})
    @DisplayName("F-BIL-18 4단계 보관한 요금 없이 종료 표시도 결제가 끝날 때 반영해 유효 사용에서 뺀다")
    void excludesNoCharge(String outcome) {
        startPayment("PAY-1");
        applyCharge.execute(correction(2, 0).isNoCharge(true).build());
        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "USED");

        applyArrearsPaymentResult.execute(closed(outcome));

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "INVALID");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("valid_use_count", 0);
    }

    @Test
    @DisplayName("F-BIL-18 4단계·D-BIL-60 탈퇴한 회원의 보관한 정정도 결제가 끝나면 반영하고 알리지 않는다")
    void correctsWithdrawnUser() {
        startPayment("PAY-1");
        applyCharge.execute(correction(2, 2_000).userId(null).build());

        applyArrearsPaymentResult.execute(closed("SUCCEEDED"));

        assertThat(fixture.row("SELECT * FROM diff_refund")).containsEntry("amount", 28_000);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-18 4단계 한 결제에 담긴 미납 여럿의 보관한 정정을 모두 반영한다")
    void correctsEach() {
        applyCharge.execute(charge("R2", 1, 8_000).endReason("ADMIN_RETURN").build());
        String second = fixture.texts("SELECT arrears_id FROM arrears WHERE rental_id = '001-R2'")
                .getFirst();
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", false, arrearsId, second);
        applyCharge.execute(correction(2, 2_000).build());
        applyCharge.execute(charge("R2", 2, 3_000).build());

        applyArrearsPaymentResult.execute(result(
                "SUCCEEDED",
                new Item("ITEM-1", "ARREARS", arrearsId, 30_000),
                new Item("ITEM-2", "ARREARS", second, 8_000)));

        assertThat(
                        fixture.texts(
                                "SELECT refund_reason_id || '=' || payment_item_id || '=' || amount FROM diff_refund ORDER BY 1"))
                .containsExactly("001-R1:2:1=ITEM-1=28000", "001-R2:2:1=ITEM-2=5000");
        assertThat(fixture.count("charge_revision WHERE result = 'HELD'")).isZero();
    }

    private void startPayment(String paymentId) {
        fixture.addArrearsPayment("Q1", "U1", "001", paymentId, false, arrearsId);
    }

    private ApplyPaymentResultCommand closed(String status) {
        return result(status, new Item("ITEM-1", "ARREARS", arrearsId, 30_000));
    }

    private static ApplyPaymentResultCommand result(String status, Item... items) {
        return ApplyPaymentResultCommand.of("PAY-1", "Q1", "U1", "001", status, START, List.of(items));
    }
}
