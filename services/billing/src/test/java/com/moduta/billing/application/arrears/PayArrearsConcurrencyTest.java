package com.moduta.billing.application.arrears;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.arrears.PayArrearsTest.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.arrears.dto.ArrearsPaymentResult;
import com.moduta.billing.application.charge.ApplyCharge;
import com.moduta.billing.application.charge.dto.ApplyChargeCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 두 pod에 함께 온 납부 요청과 결제 결과. */
@BillingTest
class PayArrearsConcurrencyTest {

    @Autowired
    PayArrears payArrears;

    @Autowired
    RequestArrearsPayment requestArrearsPayment;

    @Autowired
    ApplyArrearsPaymentResult applyArrearsPaymentResult;

    @Autowired
    ApplyCharge applyCharge;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addArrears() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addArrears("A2", "U1", "001", 2_000);
        answer(new PaymentPort.Created("PAY-1"));
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-06 A1 같은 요청이 함께 와도 시도는 하나이고 둘 다 같은 시도를 받는다")
    void requestsOnce() {
        List<Outcome<ArrearsPaymentResult>> outcomes =
                ConcurrentCalls.twice(() -> payArrears.execute(command("K1", "001", null)));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).isCreated())
                .containsExactlyInAnyOrder(true, false);
        assertThat(fixture.count("arrears_payment")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-06 A1 대상이 같은 두 요청이 함께 와도 시도는 하나이고, 두 고유값 모두 나중에 그 시도를 받는다")
    void linksBothKeys() {
        List<Outcome<ArrearsPaymentResult>> outcomes = ConcurrentCalls.together(
                () -> payArrears.execute(command("K1", "001", null)),
                () -> payArrears.execute(command("K2", "001", null)));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        String requestId =
                fixture.texts("SELECT request_id FROM arrears_payment").getFirst();
        jdbc.sql("UPDATE arrears SET active_request_id = NULL").update();
        for (String requestKey : List.of("K1", "K2")) {
            assertThat(payArrears.execute(command(requestKey, "001", null)).getArrearsPaymentId())
                    .isEqualTo(requestId);
        }
        assertThat(fixture.count("arrears_payment")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-06 E2 일부가 겹치는 두 납부가 함께 오면 미납 하나는 결제 하나에만 들어간다")
    void claimsOnce() {
        List<Outcome<ArrearsPaymentResult>> outcomes = ConcurrentCalls.together(
                () -> payArrears.execute(command("K1", "001", List.of("A1"))),
                () -> payArrears.execute(command("K2", "001", List.of("A1", "A2"))));

        assertThat(outcomes)
                .extracting(Outcome::error)
                .filteredOn(Objects::nonNull)
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.getErrorCode())
                                .isEqualTo(BillingErrorCode.BIL_ARREARS_PAYMENT_IN_PROGRESS));
        assertThat(fixture.count("arrears_payment")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-18 2단계 같은 성공이 이벤트와 결제 생성 응답으로 함께 와도 한 번 납부하고 한 번 알린다")
    void paysOnce() {
        fixture.addArrearsPayment("Q1", "U1", "001", null, true, "A1", "A2");
        answer(new PaymentPort.Closed(ApplyArrearsPaymentResultTest.succeeded()));

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(() -> requestArrearsPayment.execute("Q1"), () -> {
            applyArrearsPaymentResult.execute(ApplyArrearsPaymentResultTest.succeeded());
            return true;
        });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
        assertThat(fixture.count("ops_case")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-17·18 마지막 미납을 내는 동안 새 미납이 생겨도 새 미납의 대여 제한이 풀리지 않는다")
    void keepsNewArrears() {
        fixture.addPass("P1", "U1", "001");
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", false, "A1", "A2");

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> {
                    applyArrearsPaymentResult.execute(ApplyArrearsPaymentResultTest.succeeded());
                    return true;
                },
                () -> {
                    applyCharge.execute(ApplyChargeCommand.builder()
                            .tenantId("001")
                            .rentalId("001-R1")
                            .rentRequestId("001-R1")
                            .userId("U1")
                            .passId("P1")
                            .revision(1)
                            .amount(1_000)
                            .endReason("RETURNED")
                            .startedAt(START)
                            .build());
                    return true;
                });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 1);
        assertThat(fixture.texts("SELECT rental_id FROM arrears WHERE status = 'UNPAID'"))
                .containsExactly("001-R1");
    }

    @Test
    @DisplayName("F-BIL-06 3단계 결제 결과가 먼저 반영된 뒤에 늦게 온 결제 생성의 답은 납부를 바꾸지 않는다")
    void keepsResultAgainstLateAnswer() {
        for (PaymentPort.Creation late :
                List.of(new PaymentPort.Created("PAY-1"), new PaymentPort.Rejected(), new PaymentPort.Unconfirmed())) {
            for (String table :
                    List.of("arrears_payment_item", "arrears", "arrears_payment", "rental_charge", "member")) {
                jdbc.sql("DELETE FROM " + table).update();
            }
            fixture.addArrears("A1", "U1", "001", 3_000);
            fixture.addArrears("A2", "U1", "001", 2_000);
            fixture.addArrearsPayment("Q1", "U1", "001", null, false, "A1", "A2");
            doAnswer(call -> {
                        assertThat(fixture.row("SELECT * FROM arrears_payment"))
                                .as("늦은 답 %s를 받기 전", late)
                                .containsEntry("status", "CHECKING");
                        applyArrearsPaymentResult.execute(ApplyArrearsPaymentResultTest.succeeded());
                        return late;
                    })
                    .when(payments)
                    .createForArrears(any(), any(), any(), any());

            requestArrearsPayment.execute("Q1");

            assertThat(fixture.row("SELECT * FROM arrears_payment"))
                    .containsEntry("status", "APPLIED")
                    .containsEntry("payment_id", "PAY-1")
                    .containsEntry("end_reason", null)
                    .containsEntry("is_delay_guided", false)
                    .containsEntry("next_check_at", null);
            assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
        }
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-06 A1·E3·E4 다른 요청이 결제 번호를 저장한 뒤 늦게 온 거절과 무응답은 그 결제를 끝내지 않는다")
    void keepsPaymentIdAgainstLateAnswer() {
        fixture.addArrearsPayment("Q1", "U1", "001", null, false, "A1", "A2");
        for (PaymentPort.Creation late : List.of(new PaymentPort.Rejected(), new PaymentPort.Unconfirmed())) {
            jdbc.sql("UPDATE arrears_payment SET payment_id = NULL").update();
            doAnswer(call -> {
                        answer(new PaymentPort.Created("PAY-1"));
                        requestArrearsPayment.execute("Q1");
                        return late;
                    })
                    .when(payments)
                    .createForArrears(any(), any(), any(), any());

            requestArrearsPayment.execute("Q1");

            assertThat(fixture.row("SELECT * FROM arrears_payment"))
                    .as("늦은 답 %s", late)
                    .containsEntry("status", "CHECKING")
                    .containsEntry("payment_id", "PAY-1")
                    .containsEntry("is_delay_guided", false);
            assertThat(fixture.texts("SELECT arrears_id FROM arrears WHERE active_request_id = 'Q1'"))
                    .hasSize(2);
        }
    }

    private void answer(PaymentPort.Creation creation) {
        doAnswer(call -> creation).when(payments).createForArrears(any(), any(), any(), any());
    }
}
