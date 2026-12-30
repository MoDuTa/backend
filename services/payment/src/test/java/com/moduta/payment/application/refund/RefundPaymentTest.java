package com.moduta.payment.application.refund;

import static com.moduta.payment.PaymentTestConfig.START;
import static com.moduta.payment.PaymentTestConfig.sinceStart;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.application.refund.dto.RefundPaymentCommand;
import com.moduta.payment.application.refund.dto.RefundPaymentResult;
import com.moduta.payment.application.refund.dto.RefundResult;
import com.moduta.payment.domain.PaymentErrorCode;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@PaymentTest
class RefundPaymentTest {

    @Autowired
    RefundPayment refundPayment;

    @Autowired
    RequestRefundCancel requestRefundCancel;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PaymentFixture fixture;

    @Test
    @DisplayName("F-PAY-06 1~3단계 원 항목의 비율로 나눠 처리 중으로 접수하고, 결제 시뮬레이터를 부르지 않고 답한다")
    void accepts() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);

        RefundPaymentResult result = refund("R1", paymentId, 1000);

        assertThat(result.isCreated()).isTrue();
        RefundResult refund = result.getRefund();
        assertThat(refund.getStatus()).isEqualTo("PROCESSING");
        assertThat(refund.getRefundReasonId()).isEqualTo("R1");
        assertThat(refund.getCardCancelAmount()).isEqualTo(700);
        assertThat(refund.getMileageRestoreAmount()).isEqualTo(300);
        assertThat(refund.getAcceptedAt()).isEqualTo(START);
        assertThat(refund.getCompletedAt()).isNull();
        Map<String, Object> saved = fixture.refund(refund.getRefundId());
        assertThat(saved)
                .containsEntry("payment_id", paymentId)
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", "U1")
                .containsEntry("amount", 1000)
                .containsEntry("cancel_requested_at", null)
                .containsEntry("check_count", 0);
        assertThat(sinceStart(saved, "next_check_at")).isEqualTo(Duration.ofMinutes(1));
        assertThat(fixture.refunded(paymentId)).isEqualTo("300/700");
        assertThat(fixture.histories("REFUND", refund.getRefundId())).containsExactly(">PROCESSING BILLING");
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
        verifyNoInteractions(simulator);
    }

    @Test
    @DisplayName("D-PAY-19 1원씩 나눠 환불해도 수단마다 남은 금액 안에서 나눈다")
    void splitsWithinEachBalance() {
        String paymentId = fixture.addSucceeded("S1", 2999, 1);

        RefundResult first = refund("R1", paymentId, 1).getRefund();
        RefundResult second = refund("R2", paymentId, 1).getRefund();

        assertThat(first.getCardCancelAmount()).isEqualTo(1);
        assertThat(second.getCardCancelAmount()).isZero();
        assertThat(second.getMileageRestoreAmount()).isEqualTo(1);
        assertThat(fixture.refunded(paymentId)).isEqualTo("1/1");
    }

    @Test
    @DisplayName("F-PAY-06 A1 카드 취소액이 0원이면 접수할 때 완료하고 EV-PAY-02를 보낸다")
    void completesWithoutCard() {
        String paymentId = fixture.addSucceeded("S1", 3000, 0);

        RefundResult refund = refund("R1", paymentId, 1000).getRefund();

        assertThat(refund.getStatus()).isEqualTo("COMPLETED");
        assertThat(refund.getCompletedAt()).isEqualTo(refund.getAcceptedAt()).isEqualTo(START);
        assertThat(fixture.refund(refund.getRefundId()))
                .containsEntry("cancel_requested_at", null)
                .containsEntry("next_check_at", null);
        assertThat(fixture.histories("REFUND", refund.getRefundId())).containsExactly(">COMPLETED BILLING");
        assertThat(fixture.events("EV-PAY-02")).singleElement().satisfies(event -> {
            assertThat(event.payload().get("cardCancelAmount").asInt()).isZero();
            assertThat(event.payload().get("mileageRestoreAmount").asInt()).isEqualTo(1000);
            assertThat(event.payload().get("completedAt").asString()).isEqualTo("2026-12-19T10:00:00+09:00");
        });
        verifyNoInteractions(simulator);
    }

    @Test
    @DisplayName("F-PAY-06 1단계 같은 환불 사유 번호로 다시 부르면 새로 만들지 않고 저장한 배분과 지금 상태를 답한다")
    void answersExisting() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenReturn(CardCancelResult.CANCELED);
        String paymentId = fixture.addSucceeded("S1", 900, 2100);
        String refundId = refund("R1", paymentId, 1000).getRefund().getRefundId();

        assertThat(refund("R1", paymentId, 1000).getRefund().getStatus()).isEqualTo("PROCESSING");
        clock.advance(Duration.ofSeconds(3));
        requestRefundCancel.execute(refundId);
        RefundPaymentResult again = refund("R1", paymentId, 1000);

        assertThat(again.isCreated()).isFalse();
        assertThat(again.getRefund().getRefundId()).isEqualTo(refundId);
        assertThat(again.getRefund().getStatus()).isEqualTo("COMPLETED");
        assertThat(again.getRefund().getCardCancelAmount()).isEqualTo(700);
        assertThat(again.getRefund().getCompletedAt()).isEqualTo(START.plusSeconds(3));
        assertThat(fixture.count("refund")).isEqualTo(1);
        assertThat(fixture.refunded(paymentId)).isEqualTo("300/700");
    }

    @Test
    @DisplayName("F-PAY-06 E1 같은 환불 사유 번호에 결제나 항목, 금액이 다르면 거절한다")
    void rejectsReasonConflict() {
        String paymentId = fixture.addSucceeded("S1", 0, 3000);
        String otherId = fixture.addSucceeded("S2", 0, 3000);
        refund("R1", paymentId, 1000);

        rejects("R1", paymentId, fixture.itemId(paymentId), 999, PaymentErrorCode.PAY_REFUND_REASON_CONFLICT);
        rejects("R1", otherId, fixture.itemId(paymentId), 1000, PaymentErrorCode.PAY_REFUND_REASON_CONFLICT);
        rejects("R1", paymentId, fixture.itemId(otherId), 1000, PaymentErrorCode.PAY_REFUND_REASON_CONFLICT);
        assertThat(fixture.count("refund")).isEqualTo(1);
    }

    @Test
    @DisplayName("F-PAY-06 E1 원 결제가 없거나 그 결제의 항목이 아니면 거절한다")
    void rejectsUnknownPayment() {
        String paymentId = fixture.addSucceeded("S1", 0, 3000);
        String otherId = fixture.addSucceeded("S2", 0, 3000);

        rejects("R1", "없는 결제", fixture.itemId(paymentId), 1000, PaymentErrorCode.PAY_PAYMENT_NOT_FOUND);
        rejects("R1", paymentId, fixture.itemId(otherId), 1000, PaymentErrorCode.PAY_PAYMENT_ITEM_NOT_FOUND);
        assertThat(fixture.count("refund")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "APPROVING", "FAILED", "CANCELED", "EXPIRED"})
    @DisplayName("F-PAY-06 E1 성공한 결제가 아니면 거절한다")
    void rejectsNotSucceeded(String status) {
        String paymentId = fixture.addPending(3000);
        jdbc.sql("""
                        UPDATE payment
                        SET status = :status, request_seq = 1, mock_card = 'APPROVE',
                            closed_at = CASE WHEN :status NOT IN ('PENDING', 'APPROVING') THEN expires_at END,
                            approval_requested_at = CASE WHEN :status IN ('APPROVING', 'FAILED') THEN expires_at END,
                            next_check_at = CASE WHEN :status = 'APPROVING' THEN expires_at END,
                            fail_reason = CASE WHEN :status = 'FAILED' THEN 'DECLINED' END
                        """).param("status", status).update();

        rejects("R1", paymentId, fixture.itemId(paymentId), 1000, PaymentErrorCode.PAY_PAYMENT_NOT_SUCCEEDED);
        assertThat(fixture.count("refund")).isZero();
    }

    @Test
    @DisplayName("F-PAY-06 E1 처리 중인 환불까지 뺀 잔액을 넘으면 거절하고, 남은 금액까지는 받는다")
    void rejectsOverBalance() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);
        refund("R1", paymentId, 2000);

        rejects("R2", paymentId, fixture.itemId(paymentId), 1001, PaymentErrorCode.PAY_REFUND_EXCEEDS_BALANCE);
        assertThat(fixture.refunded(paymentId)).isEqualTo("600/1400");

        refund("R2", paymentId, 1000);
        assertThat(fixture.refunded(paymentId)).isEqualTo("900/2100");
        rejects("R3", paymentId, fixture.itemId(paymentId), 1, PaymentErrorCode.PAY_REFUND_EXCEEDS_BALANCE);
    }

    private RefundPaymentResult refund(String reasonId, String paymentId, int amount) {
        return refundPayment.execute(command(reasonId, paymentId, fixture.itemId(paymentId), amount));
    }

    private void rejects(String reasonId, String paymentId, String itemId, int amount, PaymentErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> refundPayment.execute(command(reasonId, paymentId, itemId, amount)))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private static RefundPaymentCommand command(String reasonId, String paymentId, String itemId, int amount) {
        return RefundPaymentCommand.builder()
                .refundReasonId(reasonId)
                .paymentId(paymentId)
                .paymentItemId(itemId)
                .amount(amount)
                .build();
    }
}
