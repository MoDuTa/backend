package com.moduta.payment.application.refund;

import static com.moduta.payment.PaymentTestConfig.START;
import static com.moduta.payment.PaymentTestConfig.sinceStart;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.application.refund.dto.RefundPaymentCommand;
import com.moduta.payment.domain.refund.DeclineReason;
import com.moduta.payment.domain.refund.Refund;
import com.moduta.payment.domain.refund.RefundRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-PAY-07 3·4단계. 처리 중인 환불의 카드 취소를 이어서 확정한다. */
@PaymentTest
class CheckCardCancelsTest {

    @Autowired
    RefundPayment refundPayment;

    @Autowired
    RequestRefundCancel requestRefundCancel;

    @Autowired
    CheckCardCancels checkCardCancels;

    @Autowired
    RefundRepository refunds;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PaymentFixture fixture;

    @Test
    @DisplayName("F-PAY-07 3단계 접수 뒤 1분이 지나도록 취소를 요청하지 않은 환불은 같은 환불 번호로 요청한다")
    void requestsMissedCancel() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenReturn(CardCancelResult.CANCELED);
        String paymentId = fixture.addSucceeded("S1", 900, 2100);
        String refundId = accept("R1", paymentId);

        clock.advance(Duration.ofSeconds(59));
        checkCardCancels.execute();
        verifyNoInteractions(simulator);

        clock.advance(Duration.ofSeconds(1));
        checkCardCancels.execute();
        verify(simulator).requestCancel(refundId, paymentId, 700);
        verify(simulator, never()).findCancel(anyString());
        assertThat(fixture.refund(refundId)).containsEntry("status", "COMPLETED");
        assertThat(fixture.events("EV-PAY-02")).hasSize(1);
    }

    @Test
    @DisplayName("F-PAY-07 4단계 답을 받지 못한 취소는 다시 요청하지 않고 조회해, 취소됐으면 완료로 끝낸다")
    void confirmsCanceled() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);
        String refundId = requestWithoutAnswer("R1", paymentId);
        when(simulator.findCancel(refundId)).thenReturn(CardCancelResult.CANCELED);

        clock.advance(Duration.ofMinutes(1));
        checkCardCancels.execute();

        assertThat(fixture.refund(refundId)).containsEntry("status", "COMPLETED");
        assertThat(fixture.events("EV-PAY-02")).hasSize(1);
        verify(simulator, times(1)).requestCancel(anyString(), anyString(), anyInt());
    }

    @Test
    @DisplayName("F-PAY-07 4단계 취소가 거절됐으면 사유를 저장하고 잔액을 돌려놓으며 EV-PAY-03을 보낸다")
    void confirmsDeclined() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);
        String refundId = requestWithoutAnswer("R1", paymentId);
        when(simulator.findCancel(refundId)).thenReturn(CardCancelResult.declined(DeclineReason.OVER_AMOUNT));

        clock.advance(Duration.ofMinutes(1));
        checkCardCancels.execute();

        assertThat(fixture.refund(refundId))
                .containsEntry("status", "FAILED")
                .containsEntry("decline_reason", "OVER_AMOUNT");
        assertThat(fixture.refunded(paymentId)).isEqualTo("0/0");
        assertThat(fixture.events("EV-PAY-03")).hasSize(1);
        assertThat(fixture.events("EV-PAY-02")).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-07 4단계 취소 기록이 없고 요청한 지 1분이 지났으면 같은 환불 번호로 다시 요청한다")
    void requestsAgainWhenNotFound() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);
        String refundId = requestWithoutAnswer("R1", paymentId);
        when(simulator.findCancel(refundId)).thenReturn(CardCancelResult.NOT_FOUND);

        clock.advance(Duration.ofMinutes(1));
        checkCardCancels.execute();

        verify(simulator, times(2)).requestCancel(refundId, paymentId, 700);
        assertThat(sinceStart(fixture.refund(refundId), "cancel_requested_at")).isEqualTo(Duration.ofMinutes(1));
        assertThat(sinceStart(fixture.refund(refundId), "next_check_at")).isEqualTo(Duration.ofMinutes(2));
        assertThat(fixture.refund(refundId)).containsEntry("check_count", 1);

        when(simulator.requestCancel(refundId, paymentId, 700)).thenReturn(CardCancelResult.CANCELED);
        clock.advance(Duration.ofMinutes(1));
        checkCardCancels.execute();
        assertThat(fixture.refund(refundId)).containsEntry("status", "COMPLETED");
    }

    @Test
    @DisplayName("R-PAY-03 취소 기록이 없어도 요청한 지 1분이 지나지 않았으면 다시 요청하지 않는다")
    void waitsUntilSettled() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);
        String refundId = requestWithoutAnswer("R1", paymentId);
        when(simulator.findCancel(refundId)).thenReturn(CardCancelResult.NOT_FOUND);
        jdbc.sql("UPDATE refund SET next_check_at = cancel_requested_at + INTERVAL '59 seconds'")
                .update();

        clock.advance(Duration.ofSeconds(59));
        checkCardCancels.execute();

        verify(simulator, times(1)).requestCancel(anyString(), anyString(), anyInt());
        assertThat(fixture.refund(refundId))
                .containsEntry("status", "PROCESSING")
                .containsEntry("check_count", 1);
    }

    @Test
    @DisplayName("F-PAY-07 E1·E3 답이 없으면 1분, 10분, 1시간 간격으로 계속 확인하고, 10회를 넘은 때 한 번만 알린다")
    void widensIntervalAndAlertsOnce() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);
        String refundId = requestWithoutAnswer("R1", paymentId);
        when(simulator.findCancel(refundId)).thenReturn(CardCancelResult.UNKNOWN);
        List<Duration> intervals = new ArrayList<>();

        for (int check = 1; check <= 13; check++) {
            moveToNextCheck(refundId);
            Duration checkedAt = Duration.between(START.toInstant(), clock.instant());
            checkCardCancels.execute();
            intervals.add(sinceStart(fixture.refund(refundId), "next_check_at").minus(checkedAt));
            assertThat(fixture.events("EV-COM-01")).as("%d회", check).hasSize(check > 10 ? 1 : 0);
        }

        assertThat(intervals.subList(0, 9)).containsOnly(Duration.ofMinutes(1));
        assertThat(intervals.subList(9, 13))
                .containsExactly(Duration.ofMinutes(10), Duration.ofHours(1), Duration.ofHours(1), Duration.ofHours(1));
        OutboxEvents.Saved alert = fixture.events("EV-COM-01").getFirst();
        assertThat(alert.topic()).isEqualTo("central.payment.ops-alert-requested");
        assertThat(alert.messageKey()).isEqualTo(paymentId);
        assertThat(alert.tenantId()).isEqualTo("001");
        assertThat(alert.payload().get("alertType").asString()).isEqualTo("PAY_REFUND_UNRESOLVED");
        assertThat(alert.payload().get("target").asString()).isEqualTo("ROOT");
        assertThat(alert.payload().get("priority").asString()).isEqualTo("URGENT");
        assertThat(alert.payload().get("causeId").asString()).isEqualTo("PAY_REFUND_UNRESOLVED:" + refundId);
        assertThat(alert.payload().get("businessId").asString()).isEqualTo(refundId);
        assertThat(alert.payload().get("occurredAt").asString()).isEqualTo("2026-12-19T10:20:00+09:00");
        assertThat(alert.payload().get("validUntil").asString()).isEqualTo("2026-12-20T10:20:00+09:00");
        assertThat(alert.payload().get("params").get("paymentId").asString()).isEqualTo(paymentId);
        assertThat(alert.payload().get("params").get("refundId").asString()).isEqualTo(refundId);
        assertThat(alert.payload().get("params").get("amount").asInt()).isEqualTo(700);
        assertThat(alert.payload().get("params").get("checkCount").asInt()).isEqualTo(11);

        when(simulator.findCancel(refundId)).thenReturn(CardCancelResult.CANCELED);
        moveToNextCheck(refundId);
        checkCardCancels.execute();
        assertThat(fixture.refund(refundId)).containsEntry("status", "COMPLETED");
    }

    @Test
    @DisplayName("D-PAY-13 환불 30건이 밀리고 한 건에 10초씩 답이 없어도 접수한 뒤 21분 안에 첫 경보를 보내고, 환불마다 한 번만 알린다")
    void alertsInTimeWithBacklog() {
        for (int i = 1; i <= 30; i++) {
            requestWithoutAnswer("R" + i, fixture.addSucceeded("S" + i, 0, 1000));
        }
        when(simulator.findCancel(anyString())).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(10));
            return CardCancelResult.UNKNOWN;
        });

        for (int minute = 1; minute <= 32; minute++) {
            clock.moveTo(START.plusMinutes(minute).toZonedDateTime());
            checkCardCancels.execute();
            if (minute == 19) {
                assertThat(fixture.events("EV-COM-01")).isEmpty();
            }
            if (minute == 20) {
                assertThat(fixture.events("EV-COM-01")).isNotEmpty();
            }
        }

        assertThat(fixture.events("EV-COM-01"))
                .hasSize(30)
                .extracting(alert -> alert.payload().get("businessId").asString())
                .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("D-PAY-13 환불 하나에서 예외가 나도 나머지를 확정하고, 그 환불은 다음 확인 시각으로 미룬다")
    void isolatesFailure() {
        String broken = requestWithoutAnswer("R1", fixture.addSucceeded("S1", 0, 1000));
        String normal = requestWithoutAnswer("R2", fixture.addSucceeded("S2", 0, 1000));
        when(simulator.findCancel(broken)).thenThrow(new IllegalStateException("시험"));
        when(simulator.findCancel(normal)).thenReturn(CardCancelResult.CANCELED);

        clock.advance(Duration.ofMinutes(1));
        checkCardCancels.execute();

        assertThat(fixture.refund(normal)).containsEntry("status", "COMPLETED");
        assertThat(fixture.refund(broken)).containsEntry("status", "PROCESSING").containsEntry("check_count", 1);
        assertThat(sinceStart(fixture.refund(broken), "next_check_at")).isEqualTo(Duration.ofMinutes(2));
    }

    @Test
    @DisplayName("D-PAY-25 답이 계속 늦으면 30초까지만 시작하고 남은 환불은 그대로 다음 회차에 넘긴다")
    void leavesRestToNextRound() {
        for (int i = 1; i <= 3; i++) {
            requestWithoutAnswer("R" + i, fixture.addSucceeded("S" + i, 0, 1000));
        }
        when(simulator.findCancel(anyString())).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(15));
            return CardCancelResult.UNKNOWN;
        });

        clock.advance(Duration.ofMinutes(1));
        checkCardCancels.execute();

        verify(simulator, times(2)).findCancel(anyString());
        assertThat(jdbc.sql("SELECT check_count FROM refund ORDER BY check_count")
                        .query(Integer.class)
                        .list())
                .containsExactly(0, 1, 1);
    }

    @Test
    @DisplayName("D-PAY-13 확인할 환불은 지자체별로 번갈아 고른다")
    void picksTenantsInTurn() {
        for (int i = 1; i <= 3; i++) {
            accept("R" + i, fixture.addSucceeded("S" + i, "001", 0, 1000));
        }
        accept("R4", fixture.addSucceeded("S4", "002", 0, 1000));

        assertThat(refunds.findDueChecks(START.plusMinutes(1), 2))
                .extracting(Refund::getTenantId)
                .containsExactlyInAnyOrder("001", "002");
        assertThat(refunds.findDueChecks(START.plusMinutes(1), 100)).hasSize(4);
        assertThat(refunds.findDueChecks(START.plusSeconds(59), 100)).isEmpty();
    }

    @RepeatedTest(5)
    @DisplayName("NF-PAY-02 두 pod가 같은 환불을 함께 확인해도 이벤트와 잔액 돌려놓기는 한 번만 한다")
    void reflectsOnce() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);
        accept("R0", paymentId);
        String refundId = requestWithoutAnswer("R1", paymentId);
        when(simulator.requestCancel(anyString(), any(), anyInt())).thenReturn(CardCancelResult.CANCELED);
        when(simulator.findCancel(refundId)).thenReturn(CardCancelResult.declined(DeclineReason.ANOMALY));

        clock.advance(Duration.ofMinutes(1));
        assertThat(ConcurrentCalls.twice(() -> {
                    checkCardCancels.execute();
                    return true;
                }))
                .allSatisfy(outcome -> assertThat(outcome.error()).isNull());

        assertThat(fixture.events("EV-PAY-02")).hasSize(1);
        assertThat(fixture.events("EV-PAY-03")).hasSize(1);
        assertThat(fixture.refunded(paymentId)).isEqualTo("300/700");
        assertThat(fixture.histories("REFUND", refundId))
                .containsExactly(">PROCESSING BILLING", "PROCESSING>FAILED SYSTEM");
    }

    private String requestWithoutAnswer(String reasonId, String paymentId) {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenReturn(CardCancelResult.UNKNOWN);
        String refundId = accept(reasonId, paymentId);
        requestRefundCancel.execute(refundId);
        return refundId;
    }

    private String accept(String reasonId, String paymentId) {
        return refundPayment
                .execute(RefundPaymentCommand.builder()
                        .refundReasonId(reasonId)
                        .paymentId(paymentId)
                        .paymentItemId(fixture.itemId(paymentId))
                        .amount(1000)
                        .build())
                .getRefund()
                .getRefundId();
    }

    private void moveToNextCheck(String refundId) {
        Timestamp next = (Timestamp) fixture.refund(refundId).get("next_check_at");
        clock.moveTo(next.toInstant().atZone(clock.getZone()));
    }
}
