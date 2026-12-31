package com.moduta.billing.application.payment;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.payment.PaymentResults.arrears;
import static com.moduta.billing.application.payment.PaymentResults.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.arrears.ApplyArrearsPaymentResult;
import com.moduta.billing.application.arrears.RequestArrearsPayment;
import com.moduta.billing.application.pass.ApplyPaymentResult;
import com.moduta.billing.application.pass.RequestOrderPayment;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.application.port.PaymentPort.Closed;
import com.moduta.billing.application.port.PaymentPort.Created;
import com.moduta.billing.application.port.PaymentPort.Creation;
import com.moduta.billing.application.port.PaymentPort.Rejected;
import com.moduta.billing.application.port.PaymentPort.Unconfirmed;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.sql.Timestamp;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 두 pod의 회차, EV-PAY-01, 시민의 다시 요청과 겹친 결제 확인 */
@BillingTest
class CheckPaymentsConcurrencyTest {

    @Autowired
    CheckPayments checkPayments;

    @Autowired
    RequestOrderPayment requestOrderPayment;

    @Autowired
    RequestArrearsPayment requestArrearsPayment;

    @Autowired
    ApplyPaymentResult applyPaymentResult;

    @Autowired
    ApplyArrearsPaymentResult applyArrearsPaymentResult;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 1단계 두 pod의 회차가 겹쳐도 한 건을 한 회차에 한 번만 확인한다")
    void checksOnce() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        addArrearsPayment();
        when(payments.createForPass(any(), any(), any(), anyInt())).thenReturn(new Unconfirmed());
        when(payments.createForArrears(any(), any(), any(), any())).thenReturn(new Unconfirmed());

        succeeds(ConcurrentCalls.twice(call(checkPayments::execute)));

        verify(payments, times(1)).createForPass(any(), any(), any(), anyInt());
        verify(payments, times(1)).createForArrears(any(), any(), any(), any());
        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("check_count", 1);
        assertThat(fixture.row("SELECT * FROM arrears_payment")).containsEntry("check_count", 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 1단계·F-BIL-18 확인한 결과와 이벤트가 함께 와도 발급, 납부, 알림이 한 번이다")
    void appliesOnceWithEvent() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", true);
        addArrearsPayment();
        when(payments.createForPass(any(), any(), any(), anyInt()))
                .thenReturn(new Closed(order("O1", "U1", "SUCCEEDED")));
        when(payments.createForArrears(any(), any(), any(), any()))
                .thenReturn(new Closed(arrears("Q1", "U2", "SUCCEEDED")));

        succeeds(ConcurrentCalls.together(call(checkPayments::execute), call(() -> {
            applyPaymentResult.execute(order("O1", "U1", "SUCCEEDED"));
            applyArrearsPaymentResult.execute(arrears("Q1", "U2", "SUCCEEDED"));
        })));

        assertThat(fixture.count("pass")).isOne();
        assertThat(fixture.row("SELECT * FROM arrears_payment")).containsEntry("status", "APPLIED");
        assertThat(fixture.row("SELECT * FROM member WHERE user_id = 'U2'")).containsEntry("unpaid_count", 0);
        assertThat(fixture.count("ops_case")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    static Stream<Creation> lateAnswers() {
        return Stream.of(new Created("PAY-O1"), new Unconfirmed(), new Rejected());
    }

    @ParameterizedTest
    @MethodSource("lateAnswers")
    @DisplayName("F-BIL-21 1단계 확인하는 동안 시민의 다시 요청이 결제 번호를 먼저 받았으면, 늦게 온 답이 그 결제와 확인 시각을 바꾸지 않는다")
    void keepsPaymentIdSavedMeanwhile(Creation late) {
        fixture.addPendingOrder("O1", "U1", "001", null, false);
        when(payments.createForPass(any(), any(), any(), anyInt()))
                .thenAnswer(call -> {
                    requestOrderPayment.execute("O1");
                    return late;
                })
                .thenReturn(new Created("PAY-O1"));

        checkPayments.execute();

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "PENDING")
                .containsEntry("payment_id", "PAY-O1")
                .containsEntry("check_count", 0)
                .containsEntry(
                        "next_check_at", Timestamp.from(START.plusMinutes(5).toInstant()));
    }

    @ParameterizedTest
    @MethodSource("lateAnswers")
    @DisplayName("F-BIL-21 1단계 확인하는 동안 시민의 다시 요청이 납부의 결제 번호를 먼저 받았어도 늦게 온 답이 바꾸지 않는다")
    void keepsArrearsPaymentIdSavedMeanwhile(Creation late) {
        fixture.addArrears("A-Q1", "U2", "001", 3_000);
        fixture.addArrearsPayment("Q1", "U2", "001", null, false, "A-Q1");
        when(payments.createForArrears(any(), any(), any(), any()))
                .thenAnswer(call -> {
                    requestArrearsPayment.execute("Q1");
                    return late;
                })
                .thenReturn(new Created("PAY-Q1"));

        checkPayments.execute();

        assertThat(fixture.row("SELECT * FROM arrears_payment"))
                .containsEntry("status", "CHECKING")
                .containsEntry("payment_id", "PAY-Q1")
                .containsEntry("check_count", 0)
                .containsEntry(
                        "next_check_at", Timestamp.from(START.plusMinutes(5).toInstant()));
    }

    @Test
    @DisplayName("F-BIL-21 1·4단계·D-BIL-24 목록을 읽은 뒤 확인하기 전에 결제 번호를 받은 시도는 이번 회차에서 건너뛰어, 0부터 다시 세는 횟수를 덮거나 알리지 않는다")
    void skipsPaymentIdSavedAfterListing() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        fixture.addPendingOrder("O2", "U3", "001", null, true);
        fixture.addArrears("A-Q1", "U2", "001", 3_000);
        fixture.addArrearsPayment("Q1", "U2", "001", null, true, "A-Q1");
        for (String table : List.of("purchase_order", "arrears_payment")) {
            jdbc.sql("UPDATE %s SET check_count = 10, requested_at = ?".formatted(table))
                    .param(START.minusMinutes(11))
                    .update();
        }
        when(payments.createForPass(eq("O2"), any(), any(), anyInt())).thenReturn(new Created("PAY-O2"));
        when(payments.createForArrears(any(), any(), any(), any())).thenReturn(new Created("PAY-Q1"));
        // 맨 앞의 O1을 확인하는 동안 시민이 뒤의 두 건을 다시 요청한다
        when(payments.createForPass(eq("O1"), any(), any(), anyInt())).thenAnswer(call -> {
            requestOrderPayment.execute("O2");
            requestArrearsPayment.execute("Q1");
            return new Closed(order("O1", "U1", "SUCCEEDED"));
        });

        checkPayments.execute();

        verify(payments, times(1)).createForPass(eq("O2"), any(), any(), anyInt());
        verify(payments, times(1)).createForArrears(any(), any(), any(), any());
        for (String attempt : List.of("purchase_order WHERE order_id = 'O2'", "arrears_payment")) {
            assertThat(fixture.row("SELECT * FROM " + attempt))
                    .containsEntry("check_count", 0)
                    .containsEntry("next_check_at", Timestamp.from(START.toInstant()))
                    .containsEntry("ops_alerted_at", null);
        }
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).isEmpty();
    }

    private void addArrearsPayment() {
        fixture.addArrears("A-Q1", "U2", "001", 3_000);
        fixture.addArrearsPayment("Q1", "U2", "001", "PAY-Q1", false, "A-Q1");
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
