package com.moduta.billing.application.arrears;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.arrears.dto.ArrearsPaymentResult;
import com.moduta.billing.application.arrears.dto.PayArrearsCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.application.port.PaymentPort.ArrearsItem;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

/** 회원 U1의 미납은 001의 A1(3,000원)·A2(2,000원)와 002의 A3(500원)이고, A2가 A1보다 먼저 생겼다. */
@BillingTest
@RecordApplicationEvents
class PayArrearsTest {

    @Autowired
    PayArrears payArrears;

    @Autowired
    RequestArrearsPayment requestArrearsPayment;

    @Autowired
    PaymentPort payments;

    @Autowired
    ApplicationEvents events;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addArrears() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addArrears("A2", "U1", "001", 2_000);
        fixture.addArrears("A3", "U1", "002", 500);
        fixture.addArrears("B1", "U2", "001", 700);
        jdbc.sql("UPDATE arrears SET occurred_at = occurred_at - interval '1 hour' WHERE arrears_id = 'A2'")
                .update();
        answer(new PaymentPort.Created("PAY-1"));
    }

    @Test
    @DisplayName("F-BIL-06 3단계 고른 미납과 금액을 요청으로 저장한 뒤 그 번호로 결제를 만들고 결제 번호를 답한다")
    void requestsPayment() {
        ArrearsPaymentResult result = pay("K1", List.of("A1", "A2"));

        assertThat(result.isCreated()).isTrue();
        assertThat(result.getStatus()).isEqualTo("CHECKING");
        assertThat(result.getTotalAmount()).isEqualTo(5_000);
        assertThat(result.getItems())
                .extracting(ArrearsPaymentResult.Item::getArrearsId)
                .containsExactly("A2", "A1");
        assertThat(result.getPaymentId()).isEqualTo("PAY-1");
        assertThat(result.getIsDelayGuided()).isFalse();
        assertThat(result.getEndReason()).isNull();
        verify(payments)
                .createForArrears(
                        result.getArrearsPaymentId(),
                        "U1",
                        "001",
                        List.of(new ArrearsItem("A2", 2_000), new ArrearsItem("A1", 3_000)));
        assertThat(fixture.row("SELECT * FROM arrears_payment"))
                .containsEntry("request_key", "K1")
                .containsEntry("total_amount", 5_000)
                .containsEntry("payment_id", "PAY-1")
                .containsEntry(
                        "next_check_at", Timestamp.from(START.plusMinutes(5).toInstant()));
        assertThat(fixture.texts("SELECT arrears_id FROM arrears WHERE active_request_id = '%s' ORDER BY arrears_id"
                        .formatted(result.getArrearsPaymentId())))
                .containsExactly("A1", "A2");
        assertThat(fixture.row("SELECT * FROM member WHERE user_id = 'U1'")).containsEntry("unpaid_count", 3);
        assertThat(events.stream(RequestArrearsPayment.Unconfirmed.class)).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-06 1단계 미납을 고르지 않으면 그 지자체의 본인 미납 전체를 낸다")
    void requestsAll() {
        assertThat(pay("K1", null).getTotalAmount()).isEqualTo(5_000);
    }

    @Test
    @DisplayName("F-BIL-06 3단계 운영이 종료된 지자체의 미납도, 탈퇴 처리 중인 회원도 낼 수 있다")
    void acceptsAfterTenantEnded() {
        fixture.addTenant("001", "ENDED");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        assertThat(pay("K1", null).getStatus()).isEqualTo("CHECKING");
    }

    @Test
    @DisplayName("F-BIL-06 A1 같은 요청이 다시 오면 그사이 납부가 끝났어도 처음 시도의 지금 상태를 답한다")
    void answersFirstAgain() {
        String requestId = pay("K1", List.of("A1", "A2")).getArrearsPaymentId();
        assertThat(pay("K1", List.of("A2", "A1")).isCreated()).isFalse();
        jdbc.sql("UPDATE arrears SET active_request_id = NULL").update();
        jdbc.sql("""
                UPDATE arrears_payment SET status = 'ENDED', end_reason = 'PAYMENT_NOT_COMPLETED', closed_at = now(),
                       next_check_at = NULL
                """).update();

        ArrearsPaymentResult again = pay("K1", null);

        assertThat(again.isCreated()).isFalse();
        assertThat(again.getArrearsPaymentId()).isEqualTo(requestId);
        assertThat(again.getStatus()).isEqualTo("ENDED");
        assertThat(again.getEndReason()).isEqualTo("PAYMENT_NOT_COMPLETED");
        assertThat(fixture.count("arrears_payment")).isOne();
        verify(payments, times(1)).createForArrears(any(), any(), any(), any());
    }

    @Test
    @DisplayName("F-BIL-06 A1 다른 요청이라도 진행 중인 시도의 대상 전체와 같으면 그 시도를 답한다")
    void answersSameTargets() {
        String requestId = pay("K1", null).getArrearsPaymentId();

        ArrearsPaymentResult same = pay("K2", List.of("A1", "A2"));

        assertThat(same.isCreated()).isFalse();
        assertThat(same.getArrearsPaymentId()).isEqualTo(requestId);
        assertThat(fixture.count("arrears_payment")).isOne();
    }

    @Test
    @DisplayName("F-BIL-06 A1 진행 중인 시도를 안내받은 요청이 그 시도가 끝난 뒤 다시 와도 새 결제를 만들지 않고 그 시도의 결과를 답한다")
    void answersGuidedAgain() {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-0", false, "A1", "A2");
        assertThat(pay("K2", null).getArrearsPaymentId()).isEqualTo("Q1");
        assertThat(pay("K2", null).getArrearsPaymentId()).isEqualTo("Q1");
        jdbc.sql("UPDATE arrears SET active_request_id = NULL").update();
        jdbc.sql("""
                UPDATE arrears_payment SET status = 'ENDED', end_reason = 'PAYMENT_NOT_COMPLETED', closed_at = now(),
                       next_check_at = NULL
                """).update();

        fixture.addArrears("A5", "U1", "001", 900);

        ArrearsPaymentResult again = pay("K2", null);

        assertThat(again.isCreated()).isFalse();
        assertThat(again.getArrearsPaymentId()).isEqualTo("Q1");
        assertThat(again.getStatus()).isEqualTo("ENDED");
        assertThat(again.getEndReason()).isEqualTo("PAYMENT_NOT_COMPLETED");
        assertThat(pay("K2", List.of("A2", "A1")).getArrearsPaymentId()).isEqualTo("Q1");
        verify(payments, never()).createForArrears(any(), any(), any(), any());
        ArrearsPaymentResult next = pay("K3", null);
        assertThat(next.isCreated()).isTrue();
        assertThat(next.getTotalAmount()).isEqualTo(5_900);
    }

    @Test
    @DisplayName("F-BIL-06 A1 결제 번호를 받지 못한 시도면 같은 번호로 결제 생성을 다시 요청한다")
    void requestsAgain() {
        answer(new PaymentPort.Unconfirmed());
        String requestId = pay("K1", List.of("A1")).getArrearsPaymentId();
        answer(new PaymentPort.Created("PAY-1"));

        ArrearsPaymentResult again = pay("K1", List.of("A1"));

        assertThat(again.getPaymentId()).isEqualTo("PAY-1");
        assertThat(again.getIsDelayGuided()).isFalse();
        verify(payments, times(2)).createForArrears(requestId, "U1", "001", List.of(new ArrearsItem("A1", 3_000)));
    }

    @Test
    @DisplayName("F-BIL-06 E1 다른 회원·지자체의 미납, 납부·취소된 미납, 없는 미납이 섞이거나 낼 미납이 없으면 거절한다")
    void rejectsInvalidTarget() {
        jdbc.sql("""
                UPDATE arrears SET status = 'PAID', paid_amount = amount, payment_id = 'PAY-0', payment_item_id = 'ITEM-0',
                       paid_at = occurred_at
                WHERE arrears_id = 'A2'
                """).update();

        fixture.addArrears("A4", "U1", "001", 100);
        jdbc.sql(
                        "UPDATE arrears SET status = 'CANCELED', amount = 0, canceled_at = occurred_at WHERE arrears_id = 'A4'")
                .update();

        for (String invalid : List.of("B1", "A3", "A2", "A4", "NONE")) {
            rejected(command("K1", "001", List.of("A1", invalid)), BillingErrorCode.BIL_ARREARS_INVALID_TARGET);
        }
        rejected(command("K1", "003", null), BillingErrorCode.BIL_ARREARS_INVALID_TARGET);
        assertThat(fixture.count("arrears_payment")).isZero();
        verify(payments, never()).createForArrears(any(), any(), any(), any());
    }

    @Test
    @DisplayName("F-BIL-06 E2 결제를 확인 중인 시도와 일부만 겹치면 거절하고 새 결제를 만들지 않는다")
    void rejectsOverlap() {
        pay("K1", List.of("A1"));

        rejected(command("K2", "001", List.of("A1", "A2")), BillingErrorCode.BIL_ARREARS_PAYMENT_IN_PROGRESS);
        rejected(command("K2", "001", null), BillingErrorCode.BIL_ARREARS_PAYMENT_IN_PROGRESS);
        answer(new PaymentPort.Created("PAY-2"));
        assertThat(pay("K3", List.of("A2")).isCreated()).isTrue();
        rejected(command("K4", "001", null), BillingErrorCode.BIL_ARREARS_PAYMENT_IN_PROGRESS);
        assertThat(fixture.count("arrears_payment")).isEqualTo(2);
    }

    @Test
    @DisplayName("API-BIL-07 같은 요청 고유값에 다른 지자체나 다른 미납을 담으면 거절한다")
    void rejectsKeyConflict() {
        pay("K1", List.of("A1"));

        rejected(command("K1", "001", List.of("A1", "A2")), BillingErrorCode.BIL_KEY_CONFLICT);
        rejected(command("K1", "002", null), BillingErrorCode.BIL_KEY_CONFLICT);
    }

    @Test
    @DisplayName("API-BIL-07 진행 중인 시도를 안내받은 고유값에 다른 지자체나 다른 미납을 담아도 거절한다")
    void rejectsGuidedKeyConflict() {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-0", false, "A1");
        assertThat(pay("K2", List.of("A1")).getArrearsPaymentId()).isEqualTo("Q1");

        rejected(command("K2", "001", List.of("A2")), BillingErrorCode.BIL_KEY_CONFLICT);
        rejected(command("K2", "002", null), BillingErrorCode.BIL_KEY_CONFLICT);
        assertThat(fixture.count("arrears_payment")).isOne();
    }

    @Test
    @DisplayName("API-BIL-07 거절한 요청의 고유값은 남기지 않아, 같은 고유값으로 다시 오면 그때의 상태로 확인한다")
    void forgetsRejectedKey() {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-0", false, "A1");
        rejected(command("K2", "001", null), BillingErrorCode.BIL_ARREARS_PAYMENT_IN_PROGRESS);

        assertThat(fixture.count("arrears_payment_key")).isZero();
        assertThat(pay("K2", List.of("A2")).isCreated()).isTrue();
    }

    @Test
    @DisplayName("F-BIL-06 E3 결제 생성이 거절되면 시도를 끝내고, 미납을 놓아주어 새 요청으로 다시 낼 수 있다")
    void endsRejected() {
        answer(new PaymentPort.Rejected());

        ArrearsPaymentResult result = pay("K1", List.of("A1"));

        assertThat(result.isCreated()).isTrue();
        assertThat(result.getStatus()).isEqualTo("ENDED");
        assertThat(result.getEndReason()).isEqualTo("PAYMENT_CREATE_REJECTED");
        assertThat(result.getPaymentId()).isNull();
        assertThat(result.getIsDelayGuided()).isFalse();
        assertThat(fixture.count("outbox_event")).isZero();
        answer(new PaymentPort.Created("PAY-2"));
        assertThat(pay("K2", List.of("A1")).getPaymentId()).isEqualTo("PAY-2");
    }

    @Test
    @DisplayName("F-BIL-06 E3·D-BIL-47 확인 중으로 안내한 시도가 거절되면 요청 번호로 한 번 알린다")
    void alertsRejectedAfterGuide() {
        answer(new PaymentPort.Unconfirmed());
        String requestId = pay("K1", List.of("A1")).getArrearsPaymentId();
        answer(new PaymentPort.Rejected());

        assertThat(requestArrearsPayment.execute(requestId)).isTrue();
        assertThat(requestArrearsPayment.execute(requestId)).isTrue();

        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_PAYMENT_FAILED");
            assertThat(alert.payload().get("causeId").asString()).isEqualTo(requestId);
            assertThat(alert.payload().get("params").get("sourceType").asString())
                    .isEqualTo("ARREARS_PAYMENT");
        });
    }

    @Test
    @DisplayName("F-BIL-06 E4 결제 생성의 답을 받지 못하면 확인 중으로 답하고, 응답과 따로 다시 요청하게 한다")
    void guidesUnconfirmed() {
        answer(new PaymentPort.Unconfirmed());

        ArrearsPaymentResult result = pay("K1", List.of("A1"));

        assertThat(result.isCreated()).isTrue();
        assertThat(result.getStatus()).isEqualTo("CHECKING");
        assertThat(result.getPaymentId()).isNull();
        assertThat(result.getIsDelayGuided()).isTrue();
        assertThat(fixture.row("SELECT * FROM arrears_payment"))
                .containsEntry("is_delay_guided", true)
                .containsEntry("next_check_at", Timestamp.from(START.toInstant()));
        assertThat(events.stream(RequestArrearsPayment.Unconfirmed.class))
                .containsExactly(new RequestArrearsPayment.Unconfirmed(result.getArrearsPaymentId()));
    }

    @Test
    @DisplayName("F-BIL-06 E4 결제를 부르다 오류가 나도 저장한 요청을 응답과 따로 다시 요청하게 한다")
    void retriesAfterError() {
        doAnswer(call -> {
                    throw new IllegalStateException("서버 멈춤");
                })
                .when(payments)
                .createForArrears(any(), any(), any(), any());

        assertThatIllegalStateException().isThrownBy(() -> pay("K1", List.of("A1")));

        assertThat(fixture.row("SELECT * FROM arrears_payment")).containsEntry("status", "CHECKING");
        assertThat(events.stream(RequestArrearsPayment.Unconfirmed.class)).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-06 A1·F-BIL-18 2단계 다시 부른 결제가 이미 성공했으면 그 자리에서 납부로 반영한다")
    void appliesClosed() {
        fixture.addArrearsPayment("Q1", "U1", "001", null, true, "A1", "A2");
        answer(new PaymentPort.Closed(ApplyArrearsPaymentResultTest.succeeded()));

        ArrearsPaymentResult result = pay("K-Q1", null);

        assertThat(result.getStatus()).isEqualTo("APPLIED");
        assertThat(result.getPaymentId()).isEqualTo("PAY-1");
        assertThat(result.getIsDelayGuided()).isFalse();
        assertThat(fixture.row("SELECT * FROM member WHERE user_id = 'U1'")).containsEntry("unpaid_count", 1);
    }

    @Test
    @DisplayName("F-BIL-18 E1 다시 부른 결제의 결과가 저장한 요청과 다르면 반영하지 않고 확인 중으로 답한다")
    void guidesMismatch() {
        fixture.addArrearsPayment("Q1", "U1", "001", null, false, "A1");
        answer(new PaymentPort.Closed(ApplyArrearsPaymentResultTest.succeeded()));

        ArrearsPaymentResult result = pay("K-Q1", List.of("A1"));

        assertThat(result.getStatus()).isEqualTo("CHECKING");
        assertThat(result.getIsDelayGuided()).isTrue();
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("target_type", "ARREARS_PAYMENT");
        assertThat(fixture.row("SELECT * FROM arrears_payment")).containsEntry("is_delay_guided", true);
    }

    private ArrearsPaymentResult pay(String requestKey, @Nullable List<String> arrearsIds) {
        return payArrears.execute(command(requestKey, "001", arrearsIds));
    }

    static PayArrearsCommand command(String requestKey, String tenantId, @Nullable List<String> arrearsIds) {
        return PayArrearsCommand.builder()
                .userId("U1")
                .requestKey(requestKey)
                .tenantId(tenantId)
                .arrearsIds(arrearsIds)
                .build();
    }

    /** {@code when}은 앞에서 정한 답을 한 번 실행하므로 쓰지 않는다. */
    private void answer(PaymentPort.Creation creation) {
        doAnswer(call -> creation).when(payments).createForArrears(any(), any(), any(), any());
    }

    private void rejected(PayArrearsCommand command, BillingErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> payArrears.execute(command))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(expected);
    }
}
