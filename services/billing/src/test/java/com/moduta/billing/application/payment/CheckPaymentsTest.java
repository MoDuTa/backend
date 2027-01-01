package com.moduta.billing.application.payment;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.payment.PaymentResults.arrears;
import static com.moduta.billing.application.payment.PaymentResults.order;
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
import com.moduta.billing.application.arrears.ApplyArrearsPaymentResult;
import com.moduta.billing.application.pass.ApplyPaymentResult;
import com.moduta.billing.application.pass.RequestOrderPayment;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.application.port.PaymentPort.ArrearsItem;
import com.moduta.billing.application.port.PaymentPort.Closed;
import com.moduta.billing.application.port.PaymentPort.Created;
import com.moduta.billing.application.port.PaymentPort.Creation;
import com.moduta.billing.application.port.PaymentPort.Rejected;
import com.moduta.billing.application.port.PaymentPort.Unconfirmed;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

@BillingTest
class CheckPaymentsTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    CheckPayments checkPayments;

    @Autowired
    RequestOrderPayment requestOrderPayment;

    @Autowired
    ApplyPaymentResult applyPaymentResult;

    @Autowired
    ApplyArrearsPaymentResult applyArrearsPaymentResult;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("S1·F-BIL-21 1단계 이벤트가 오지 않은 구매의 성공을 같은 번호와 금액으로 확인해 반영하고, 늦게 온 이벤트로 다시 발급하지 않는다")
    void appliesOrderSuccess() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        answerOrder("O1", new Closed(order("O1", "U1", "SUCCEEDED")));

        checkPayments.execute();
        clock.advance(Duration.ofHours(2));
        checkPayments.execute();
        applyPaymentResult.execute(order("O1", "U1", "SUCCEEDED"));

        verify(payments, times(1)).createForPass("O1", "U1", "001", 30_000);
        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("next_check_at", null);
        assertThat(fixture.count("pass")).isOne();
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("S1·F-BIL-21 1단계 이벤트가 오지 않은 납부의 성공을 같은 번호와 항목으로 확인해 반영하고, 늦게 온 이벤트로 다시 반영하지 않는다")
    void appliesArrearsSuccess() {
        addArrearsPayment("Q1", "U1", "001", "PAY-Q1", false);
        answerArrears("Q1", new Closed(arrears("Q1", "U1", "SUCCEEDED")));

        checkPayments.execute();
        clock.advance(Duration.ofHours(2));
        checkPayments.execute();
        applyArrearsPaymentResult.execute(arrears("Q1", "U1", "SUCCEEDED"));

        verify(payments, times(1)).createForArrears("Q1", "U1", "001", List.of(new ArrearsItem("A-Q1", 3_000)));
        assertThat(fixture.row("SELECT * FROM arrears_payment"))
                .containsEntry("status", "APPLIED")
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("status", "PAID");
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
        assertThat(fixture.count("ops_case")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "CANCELED", "EXPIRED"})
    @DisplayName("S1·F-BIL-18 3단계 이벤트가 오지 않은 결제의 불성립을 확인하면 주문을 취소하고 납부 시도를 끝내 다시 결제할 수 있게 한다")
    void appliesFailure(String status) {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        addArrearsPayment("Q1", "U2", "001", "PAY-Q1", false);
        answerOrder("O1", new Closed(order("O1", "U1", status)));
        answerArrears("Q1", new Closed(arrears("Q1", "U2", status)));

        checkPayments.execute();

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "CANCELED")
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM arrears_payment"))
                .containsEntry("status", "ENDED")
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "UNPAID")
                .containsEntry("active_request_id", null);
    }

    @Test
    @DisplayName("F-BIL-21 1단계 결제 번호를 받은 시도는 요청 5분 뒤부터 1분마다 확인한다")
    void waitsFiveMinutes() {
        fixture.addPendingOrder("O1", "U1", "001", null, false);
        answerOrder("O1", new Created("PAY-O1"));
        requestOrderPayment.execute("O1");

        clock.moveTo(START.plusMinutes(4).toZonedDateTime());
        checkPayments.execute();
        verify(payments, times(1)).createForPass(any(), any(), any(), anyInt());

        for (int minute = 5; minute <= 7; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkPayments.execute();
        }
        verify(payments, times(4)).createForPass(any(), any(), any(), anyInt());
        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("check_count", 3)
                .containsEntry("next_check_at", at(START.plusMinutes(8)));
    }

    @Test
    @DisplayName("F-BIL-21 1·4단계·D-BIL-24 결제 번호가 없으면 다음 회차부터 1분마다 부르고, 번호를 받으면 확인 횟수를 0부터 다시 센다")
    void asksUntilPaymentId() {
        fixture.addPendingOrder("O1", "U1", "001", null, true);
        addArrearsPayment("Q1", "U2", "001", null, true);
        answerOrder("O1", new Unconfirmed());
        answerArrears("Q1", new Unconfirmed());

        for (int minute = 1; minute <= 15; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkPayments.execute();
        }
        verify(payments, times(15)).createForPass("O1", "U1", "001", 30_000);
        verify(payments, times(15)).createForArrears(eq("Q1"), any(), any(), any());

        answerOrder("O1", new Created("PAY-O1"));
        answerArrears("Q1", new Created("PAY-Q1"));
        clock.moveTo(START.plusMinutes(16).toZonedDateTime());
        checkPayments.execute();
        for (String table : List.of("purchase_order", "arrears_payment")) {
            assertThat(fixture.row("SELECT * FROM " + table))
                    .containsEntry("check_count", 0)
                    .containsEntry("next_check_at", at(START.plusMinutes(17)));
        }

        clock.moveTo(START.plusMinutes(17).toZonedDateTime());
        checkPayments.execute();
        for (String table : List.of("purchase_order", "arrears_payment")) {
            assertThat(fixture.row("SELECT * FROM " + table))
                    .containsEntry("check_count", 1)
                    .containsEntry("next_check_at", at(START.plusMinutes(18)));
        }
    }

    @Test
    @DisplayName("F-BIL-02 E2·F-BIL-06 E3 결제 번호가 없는 시도의 결제 생성이 거절되면 끝내고, 확인 중으로 안내한 회원에게 알린다")
    void endsRejected() {
        fixture.addPendingOrder("O1", "U1", "001", null, true);
        addArrearsPayment("Q1", "U2", "001", null, true);
        answerOrder("O1", new Rejected());
        answerArrears("Q1", new Rejected());

        checkPayments.execute();

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("cancel_reason", "PAYMENT_CREATE_REJECTED");
        assertThat(fixture.row("SELECT * FROM arrears_payment")).containsEntry("end_reason", "PAYMENT_CREATE_REJECTED");
        assertThat(userAlerts()).containsExactlyInAnyOrder("BIL_PAYMENT_FAILED O1", "BIL_PAYMENT_FAILED Q1");
    }

    @Test
    @DisplayName("F-BIL-18 5단계·D-BIL-47 확인 중으로 안내한 뒤 payment가 복구돼 만들어진 결제가 만료되면 회원에게 한 번 알린다")
    void alertsExpiredAfterRecovery() {
        fixture.addPendingOrder("O1", "U1", "001", null, true);
        answerOrder("O1", new Created("PAY-O1"));
        clock.moveTo(START.plusMinutes(12).toZonedDateTime());
        checkPayments.execute();
        assertThat(userAlerts()).isEmpty();

        answerOrder("O1", new Closed(order("O1", "U1", "EXPIRED")));
        clock.moveTo(START.plusMinutes(16).toZonedDateTime());
        checkPayments.execute();
        applyPaymentResult.execute(order("O1", "U1", "EXPIRED"));

        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("status", "CANCELED");
        assertThat(userAlerts()).containsExactly("BIL_PAYMENT_FAILED PAY-O1");
    }

    static Stream<Creation> unresolved() {
        return Stream.of(new Created("PAY-1"), new Unconfirmed(), new Rejected());
    }

    @ParameterizedTest
    @MethodSource("unresolved")
    @DisplayName("F-BIL-21 E1·S1 E1 결제 번호가 있는 시도는 진행 중이거나 답이 없거나 거절돼도 상태를 유지하고 1분 뒤 다시 확인한다")
    void keepsUnresolved(Creation creation) {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        addArrearsPayment("Q1", "U2", "001", "PAY-Q1", false);
        answerOrder("O1", creation);
        answerArrears("Q1", creation);

        checkPayments.execute();
        checkPayments.execute();
        clock.advance(Duration.ofMinutes(1));
        checkPayments.execute();

        verify(payments, times(2)).createForPass(any(), any(), any(), anyInt());
        verify(payments, times(2)).createForArrears(any(), any(), any(), any());
        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "PENDING")
                .containsEntry("payment_id", "PAY-O1")
                .containsEntry("is_delay_guided", false)
                .containsEntry("check_count", 2);
        assertThat(fixture.row("SELECT * FROM arrears_payment"))
                .containsEntry("status", "CHECKING")
                .containsEntry("payment_id", "PAY-Q1")
                .containsEntry("is_delay_guided", false)
                .containsEntry("check_count", 2);
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"8, 5, 1, 0", "9, 5, 10, 0", "9, 14, 6, 0", "10, 15, 60, 1", "3, 20, 1, 1"})
    @DisplayName("F-BIL-21 4단계·E2·D-BIL-25 1분, 10분, 1시간으로 늘리되 20분이 되는 때를 넘기지 않고, 10회나 20분을 넘으면 ROOT에 알린다")
    void widensInterval(int checked, int elapsedMinutes, int nextMinutes, int alerts) {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        addArrearsPayment("Q1", "U2", "001", "PAY-Q1", false);
        for (String table : List.of("purchase_order", "arrears_payment")) {
            jdbc.sql("UPDATE %s SET check_count = ?, requested_at = ?".formatted(table))
                    .param(checked)
                    .param(START.minusMinutes(elapsedMinutes))
                    .update();
        }

        checkPayments.execute();

        for (String table : List.of("purchase_order", "arrears_payment")) {
            assertThat(fixture.row("SELECT * FROM " + table))
                    .containsEntry("check_count", checked + 1)
                    .containsEntry("next_check_at", at(START.plusMinutes(nextMinutes)));
        }
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(alerts * 2);
    }

    @Test
    @DisplayName("F-BIL-21 E2 시도마다 한 번만 알리고 확인을 계속하며, 이번 확인에서 끝난 시도는 알리지 않는다")
    void alertsOnce() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        fixture.addPendingOrder("O2", "U2", "001", "PAY-O2", false);
        addArrearsPayment("Q1", "U3", "002", "PAY-Q1", false);
        jdbc.sql("UPDATE purchase_order SET check_count = 10").update();
        jdbc.sql("UPDATE arrears_payment SET check_count = 10").update();
        answerOrder("O2", new Closed(order("O2", "U2", "FAILED")));

        checkPayments.execute();
        clock.advance(Duration.ofHours(1));
        checkPayments.execute();

        verify(payments, times(2)).createForPass(eq("O1"), any(), any(), anyInt());
        List<OutboxEvents.Saved> alerts = OutboxEvents.ofType(jdbc, "EV-COM-01");
        assertThat(alerts).extracting(OutboxEvents.Saved::tenantId).containsExactly("001", "002");
        assertThat(alerts)
                .extracting(alert -> alert.payload().get("alertType").asString())
                .containsOnly("BIL_CHECK_OVERDUE");
        assertThat(alerts)
                .extracting(alert -> alert.payload().get("causeId").asString())
                .containsExactly("O1", "Q1");
        assertThat(alerts)
                .extracting(alert -> alert.payload().get("businessId").asString())
                .containsExactly("O1", "Q1");
        assertThat(alerts)
                .extracting(alert -> alert.payload().get("params"))
                .containsExactly(JSON.readTree("""
                        {"targetType":"ORDER","checkCount":11}"""), JSON.readTree("""
                        {"targetType":"ARREARS_PAYMENT","checkCount":11}"""));
    }

    @Test
    @DisplayName("F-BIL-21 E2·D-BIL-24 11번째 확인에서 결제 번호를 받으면 알리지 않고, 그 뒤에도 20분이 지나도록 끝나지 않으면 알린다")
    void keepsAlertForNewPaymentId() {
        fixture.addPendingOrder("O1", "U1", "001", null, true);
        addArrearsPayment("Q1", "U2", "001", null, true);
        for (String table : List.of("purchase_order", "arrears_payment")) {
            jdbc.sql("UPDATE %s SET check_count = 10, requested_at = ?".formatted(table))
                    .param(START.minusMinutes(11))
                    .update();
        }
        answerOrder("O1", new Created("PAY-O1"));
        answerArrears("Q1", new Created("PAY-Q1"));

        checkPayments.execute();

        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).isEmpty();
        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("check_count", 0)
                .containsEntry("ops_alerted_at", null);

        for (int minute = 1; minute <= 9; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkPayments.execute();
        }
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(2);
    }

    @Test
    @DisplayName("S1·F-BIL-18 E1 확인한 결과의 금액이 다르면 주문을 그대로 두고 확인할 건을 한 번만 남기며 확인을 계속한다")
    void holdsMismatch() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        answerOrder(
                "O1",
                new Closed(ApplyPaymentResultCommand.of(
                        "PAY-O1",
                        "O1",
                        "U1",
                        "001",
                        "SUCCEEDED",
                        START,
                        List.of(new ApplyPaymentResultCommand.Item("ITEM-O1", "PASS", "O1", 29_000)))));

        checkPayments.execute();
        clock.advance(Duration.ofMinutes(1));
        checkPayments.execute();

        verify(payments, times(2)).createForPass(any(), any(), any(), anyInt());
        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "PENDING")
                .containsEntry("next_check_at", at(START.plusMinutes(2)));
        assertThat(fixture.count("pass")).isZero();
        assertThat(fixture.count("ops_case")).isOne();
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-21 1단계 결제 번호를 요청 5분이 지나 받아도 같은 회차에 다른 pod가 다시 확인하지 않는다")
    void checksLateNumberOnce() {
        fixture.addPendingOrder("O1", "U1", "001", null, true);
        addArrearsPayment("Q1", "U2", "001", null, true);
        answerOrder("O1", new Created("PAY-O1"));
        answerArrears("Q1", new Created("PAY-Q1"));
        clock.moveTo(START.plusMinutes(10).toZonedDateTime());

        checkPayments.execute();
        clock.advance(Duration.ofSeconds(20));
        checkPayments.execute();

        verify(payments, times(1)).createForPass(any(), any(), any(), anyInt());
        verify(payments, times(1)).createForArrears(any(), any(), any(), any());
        for (String table : List.of("purchase_order", "arrears_payment")) {
            assertThat(fixture.row("SELECT * FROM " + table))
                    .containsEntry("check_count", 0)
                    .containsEntry("next_check_at", at(START.plusMinutes(11)));
        }
    }

    @Test
    @DisplayName("F-BIL-21 4단계 한 회차에 지자체마다 100건까지 확인하고 나머지는 다음 회차가 이어서 본다")
    void limitsPerTenant() {
        for (int index = 1; index <= 101; index++) {
            fixture.addPendingOrder("O" + index, "U" + index, "001", "PAY-O" + index, false);
        }
        fixture.addPendingOrder("O200", "U200", "002", "PAY-O200", false);

        checkPayments.execute();
        verify(payments, times(101)).createForPass(any(), any(), any(), anyInt());
        verify(payments, times(1)).createForPass(eq("O200"), any(), any(), anyInt());

        checkPayments.execute();
        verify(payments, times(102)).createForPass(any(), any(), any(), anyInt());
        assertThat(fixture.count("purchase_order WHERE check_count = 1")).isEqualTo(102);
    }

    @Test
    @DisplayName("F-BIL-21 E2·D-BIL-25 payment가 응답하지 않아 미결이 한 회차 분량의 8배로 쌓여도 20분에 ROOT에 알리고, 구매와 납부 모두 30분 안에 알린다")
    void alertsInTimeWithBacklog() {
        for (int index = 1; index <= 40; index++) {
            fixture.addPendingOrder("O" + index, "UO" + index, "001", null, true);
            addArrearsPayment("Q" + index, "UQ" + index, "001", null, true);
        }
        // 한 건마다 제한 시간 3초를 다 기다린다. 한 회차에 10건이다
        when(payments.createForPass(any(), any(), any(), anyInt())).thenAnswer(call -> timeOut());
        when(payments.createForArrears(any(), any(), any(), any())).thenAnswer(call -> timeOut());

        for (int minute = 0; minute < 20; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkPayments.execute();
        }
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).isEmpty();
        assertThat(fixture.row("SELECT max(check_count) AS most FROM purchase_order"))
                .containsEntry("most", 3);

        clock.moveTo(START.plusMinutes(20).toZonedDateTime());
        checkPayments.execute();
        assertThat(fixture.count("purchase_order WHERE ops_alerted_at IS NOT NULL"))
                .isEqualTo(5);
        assertThat(fixture.count("arrears_payment WHERE ops_alerted_at IS NOT NULL"))
                .isEqualTo(5);

        for (int minute = 21; minute < 30; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkPayments.execute();
        }
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(80);
    }

    @ParameterizedTest
    @ValueSource(strings = {"purchase_order", "arrears_payment"})
    @DisplayName("F-BIL-21 4단계·E2 미결이 한 지자체에 몰려 있어도, 알릴 때가 된 건을 먼저 확인해 몰린 지자체의 경보가 밀리지 않는다")
    void alertsInTimeWithUnevenTenants(String table) {
        // 001에 71건, 나머지 9곳에 1건씩. 번갈아서만 고르면 001은 한 회차에 1건뿐이다
        for (int index = 1; index <= 80; index++) {
            String tenantId = index <= 71 ? "001" : "%03d".formatted(index - 70);
            if (table.equals("purchase_order")) {
                fixture.addPendingOrder("O" + index, "U" + index, tenantId, null, true);
            } else {
                addArrearsPayment("Q" + index, "U" + index, tenantId, null, true);
            }
        }
        when(payments.createForPass(any(), any(), any(), anyInt())).thenAnswer(call -> timeOut());
        when(payments.createForArrears(any(), any(), any(), any())).thenAnswer(call -> timeOut());

        for (int minute = 0; minute < 29; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkPayments.execute();
        }

        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(80);
    }

    private Unconfirmed timeOut() {
        clock.advance(Duration.ofSeconds(3));
        return new Unconfirmed();
    }

    @Test
    @DisplayName("F-BIL-21 4단계 한 건에서 예외가 나도 나머지를 계속하고, 그 건은 뒤로 미뤄 다시 확인하며 되풀이되면 알린다")
    void continuesAfterError() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        addArrearsPayment("Q1", "U2", "001", "PAY-Q1", false);
        jdbc.sql("UPDATE purchase_order SET check_count = 10").update();
        when(payments.createForPass(any(), any(), any(), anyInt())).thenThrow(new IllegalStateException("시험"));
        answerArrears("Q1", new Closed(arrears("Q1", "U2", "SUCCEEDED")));

        checkPayments.execute();

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "PENDING")
                .containsEntry("next_check_at", at(START.plusHours(1)));
        assertThat(fixture.row("SELECT * FROM arrears_payment")).containsEntry("status", "APPLIED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-21 4단계·D-BIL-25 구매와 납부를 번갈아, 그 안에서는 지자체별로 번갈아 확인한다")
    void takesTurns() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        fixture.addPendingOrder("O2", "U2", "001", "PAY-O2", false);
        fixture.addPendingOrder("O3", "U3", "002", "PAY-O3", false);
        fixture.addPendingOrder("O4", "U4", "002", "PAY-O4", false);
        addArrearsPayment("Q1", "U5", "001", "PAY-Q1", false);
        addArrearsPayment("Q2", "U6", "001", "PAY-Q2", false);
        addArrearsPayment("Q3", "U7", "002", "PAY-Q3", false);
        jdbc.sql("UPDATE purchase_order SET next_check_at = ? WHERE order_id = 'O4'")
                .param(START.plusSeconds(1))
                .update();

        checkPayments.execute();

        InOrder order = inOrder(payments);
        order.verify(payments).createForPass(eq("O1"), any(), any(), anyInt());
        order.verify(payments).createForArrears(eq("Q1"), any(), any(), any());
        order.verify(payments).createForPass(eq("O3"), any(), any(), anyInt());
        order.verify(payments).createForArrears(eq("Q3"), any(), any(), any());
        order.verify(payments).createForPass(eq("O2"), any(), any(), anyInt());
        order.verify(payments).createForArrears(eq("Q2"), any(), any(), any());
        verify(payments, never()).createForPass(eq("O4"), any(), any(), anyInt());
    }

    @Test
    @DisplayName("F-BIL-21 1단계 끝난 주문과 납부 시도는 확인하지 않는다")
    void skipsClosed() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        addArrearsPayment("Q1", "U2", "001", "PAY-Q1", false);
        applyPaymentResult.execute(order("O1", "U1", "SUCCEEDED"));
        applyArrearsPaymentResult.execute(arrears("Q1", "U2", "FAILED"));

        checkPayments.execute();

        verifyNoInteractions(payments);
    }

    /** 3,000원짜리 미납 하나를 담은 요청 */
    private void addArrearsPayment(
            String requestId, String userId, String tenantId, @Nullable String paymentId, boolean isDelayGuided) {
        fixture.addArrears("A-" + requestId, userId, tenantId, 3_000);
        fixture.addArrearsPayment(requestId, userId, tenantId, paymentId, isDelayGuided, "A-" + requestId);
    }

    private void answerOrder(String orderId, Creation creation) {
        when(payments.createForPass(eq(orderId), any(), any(), anyInt())).thenReturn(creation);
    }

    private void answerArrears(String requestId, Creation creation) {
        when(payments.createForArrears(eq(requestId), any(), any(), any())).thenReturn(creation);
    }

    /** 회원에게 보낸 알림의 종류와 원인 번호 */
    private List<String> userAlerts() {
        return OutboxEvents.ofType(jdbc, "EV-BIL-03").stream()
                .map(alert -> alert.payload().get("alertType").asString() + " "
                        + alert.payload().get("causeId").asString())
                .toList();
    }

    private static Timestamp at(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
