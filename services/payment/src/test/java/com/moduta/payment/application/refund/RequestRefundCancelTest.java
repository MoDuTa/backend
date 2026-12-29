package com.moduta.payment.application.refund;

import static com.moduta.payment.PaymentTestConfig.sinceStart;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.application.refund.dto.RefundPaymentCommand;
import com.moduta.payment.application.refund.dto.RefundResult;
import com.moduta.payment.domain.refund.DeclineReason;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@PaymentTest
class RequestRefundCancelTest {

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

    private String paymentId = "";
    private String refundId = "";

    @BeforeEach
    void acceptRefund() {
        paymentId = fixture.addSucceeded("S1", 900, 2100);
        refundId = refund("R1", 1000).getRefundId();
        clock.advance(Duration.ofSeconds(3));
    }

    @Test
    @DisplayName("F-PAY-06 4~5단계 카드 몫만 환불 번호로 취소하고, 취소되면 완료로 끝내며 EV-PAY-02를 보낸다")
    void completes() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenAnswer(call -> {
            // 요청하기 전에 요청 시각을 저장해 두었다
            assertThat(sinceStart(fixture.refund(refundId), "cancel_requested_at"))
                    .isEqualTo(Duration.ofSeconds(3));
            clock.advance(Duration.ofSeconds(2));
            return CardCancelResult.CANCELED;
        });

        requestRefundCancel.execute(refundId);

        verify(simulator).requestCancel(refundId, paymentId, 700);
        Map<String, Object> saved = fixture.refund(refundId);
        assertThat(saved).containsEntry("status", "COMPLETED").containsEntry("next_check_at", null);
        assertThat(sinceStart(saved, "completed_at")).isEqualTo(Duration.ofSeconds(5));
        assertThat(fixture.refunded(paymentId)).isEqualTo("300/700");
        assertThat(fixture.histories("REFUND", refundId))
                .containsExactly(">PROCESSING BILLING", "PROCESSING>COMPLETED SYSTEM");
        assertThat(OutboxEvents.all(jdbc)).singleElement().satisfies(event -> {
            assertThat(event.eventType()).isEqualTo("EV-PAY-02");
            assertThat(event.schemaVersion()).isEqualTo(1);
            assertThat(event.topic()).isEqualTo("central.payment.refund-completed");
            assertThat(event.messageKey()).isEqualTo(paymentId);
            assertThat(event.tenantId()).isEqualTo("001");
            assertThat(event.payload()).isEqualTo(json("""
                            {"refundId":"%s","refundReasonId":"R1","paymentId":"%s","paymentItemId":"%s","userId":"U1",\
                            "tenantId":"001","itemType":"ARREARS","amount":1000,"cardCancelAmount":700,\
                            "mileageRestoreAmount":300,"completedAt":"2026-12-19T10:00:05+09:00"}""", refundId, paymentId, fixture.itemId(paymentId)));
        });
    }

    @Test
    @DisplayName("F-PAY-06 E2 취소가 거절되면 실패로 끝내고 예약한 금액을 잔액에 돌려놓으며 EV-PAY-03을 보낸다")
    void failsWhenDeclined() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt()))
                .thenReturn(CardCancelResult.declined(DeclineReason.ANOMALY));

        requestRefundCancel.execute(refundId);

        Map<String, Object> saved = fixture.refund(refundId);
        assertThat(saved)
                .containsEntry("status", "FAILED")
                .containsEntry("fail_reason", "CANCEL_DECLINED")
                .containsEntry("decline_reason", "ANOMALY")
                .containsEntry("completed_at", null);
        assertThat(sinceStart(saved, "failed_at")).isEqualTo(Duration.ofSeconds(3));
        assertThat(fixture.refunded(paymentId)).isEqualTo("0/0");
        assertThat(fixture.histories("REFUND", refundId))
                .containsExactly(">PROCESSING BILLING", "PROCESSING>FAILED SYSTEM");
        assertThat(OutboxEvents.all(jdbc)).singleElement().satisfies(event -> {
            assertThat(event.eventType()).isEqualTo("EV-PAY-03");
            assertThat(event.topic()).isEqualTo("central.payment.refund-failed");
            assertThat(event.messageKey()).isEqualTo(paymentId);
            assertThat(event.tenantId()).isEqualTo("001");
            assertThat(event.payload()).isEqualTo(json("""
                            {"refundId":"%s","refundReasonId":"R1","paymentId":"%s","paymentItemId":"%s",\
                            "failReason":"CANCEL_DECLINED","declineReason":"ANOMALY"}""", refundId, paymentId, fixture.itemId(paymentId)));
        });
    }

    @Test
    @DisplayName("D-PAY-17 실패한 환불은 자기가 예약한 금액만 돌려놓고, 새 환불 사유 번호로 다시 환불할 수 있다")
    void releasesOnlyItsOwnAmount() {
        String otherId = refund("R2", 2000).getRefundId();
        when(simulator.requestCancel(refundId, paymentId, 700)).thenReturn(CardCancelResult.declined(null));

        requestRefundCancel.execute(refundId);

        assertThat(fixture.refund(refundId)).containsEntry("status", "FAILED").containsEntry("decline_reason", null);
        assertThat(fixture.refund(otherId)).containsEntry("status", "PROCESSING");
        assertThat(fixture.refunded(paymentId)).isEqualTo("600/1400");
        assertThat(refund("R3", 1000).getCardCancelAmount()).isEqualTo(700);
        assertThat(fixture.refunded(paymentId)).isEqualTo("900/2100");
    }

    @Test
    @DisplayName("F-PAY-06 E3 결제 시뮬레이터가 답하지 않으면 처리 중으로 두고, 요청 1분 뒤부터 F-PAY-07이 확인하게 한다")
    void keepsProcessingWithoutAnswer() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenReturn(CardCancelResult.UNKNOWN);

        requestRefundCancel.execute(refundId);

        Map<String, Object> saved = fixture.refund(refundId);
        assertThat(saved).containsEntry("status", "PROCESSING").containsEntry("check_count", 0);
        assertThat(sinceStart(saved, "next_check_at")).isEqualTo(Duration.ofSeconds(63));
        assertThat(fixture.refunded(paymentId)).isEqualTo("300/700");
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-06 4단계 이미 요청했거나 끝난 환불은 다시 요청하지 않는다")
    void requestsOnce() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenReturn(CardCancelResult.UNKNOWN);

        requestRefundCancel.execute(refundId);
        requestRefundCancel.execute(refundId);

        verify(simulator, times(1)).requestCancel(anyString(), anyString(), anyInt());
    }

    @Test
    @DisplayName("F-PAY-06 A1 카드 취소액이 없는 환불은 취소를 요청하지 않는다")
    void skipsWithoutCard() {
        String mileageOnly = fixture.addSucceeded("S2", 1000, 0);
        RefundResult refund = refundPayment
                .execute(RefundPaymentCommand.builder()
                        .refundReasonId("R9")
                        .paymentId(mileageOnly)
                        .paymentItemId(fixture.itemId(mileageOnly))
                        .amount(1000)
                        .build())
                .getRefund();

        requestRefundCancel.execute(refund.getRefundId());

        verifyNoInteractions(simulator);
    }

    private static JsonNode json(String format, Object... values) {
        return JsonMapper.shared().readTree(format.formatted(values));
    }

    private RefundResult refund(String reasonId, int amount) {
        return refundPayment
                .execute(RefundPaymentCommand.builder()
                        .refundReasonId(reasonId)
                        .paymentId(paymentId)
                        .paymentItemId(fixture.itemId(paymentId))
                        .amount(amount)
                        .build())
                .getRefund();
    }
}
