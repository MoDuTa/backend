package com.moduta.payment.application.refund;

import static com.moduta.payment.PaymentTestConfig.approval;
import static com.moduta.payment.PaymentTestConfig.sinceStart;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.payment.CheckApprovals;
import com.moduta.payment.application.payment.RequestPaymentApproval;
import com.moduta.payment.application.port.ApprovalLookupResult;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.payment.MockCard;
import com.moduta.payment.domain.refund.DeclineReason;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** F-PAY-07 E2. 거래 없음으로 끝낸 결제에서 늦은 승인을 찾은 다음의 이상 취소. */
@PaymentTest
class CheckAbnormalCancelsTest {

    @Autowired
    CheckCardCancels checkCardCancels;

    @Autowired
    CheckApprovals checkApprovals;

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    MileagePort mileage;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    MovableClock clock;

    @Autowired
    PaymentFixture fixture;

    private String paymentId = "";

    /** 마일리지 900P와 카드 2,100원의 결제를 거래 없음으로 끝냈고 10분 뒤 승인을 찾았다. */
    @BeforeEach
    void detectLateApproval() {
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(MileageHoldResult.HELD);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.UNKNOWN);
        when(simulator.findApproval(anyString()))
                .thenReturn(ApprovalLookupResult.NOT_FOUND, ApprovalLookupResult.APPROVED);
        paymentId = fixture.addPending(3000);
        requestPaymentApproval.execute(approval(paymentId, 900, MockCard.APPROVE));
        clock.advance(Duration.ofMinutes(1));
        checkApprovals.execute();
        clock.advance(Duration.ofMinutes(10));
        checkApprovals.execute();
    }

    @Test
    @DisplayName("D-PAY-22 늦은 승인을 찾으면 취소 번호를 먼저 저장하고, 이때는 알리지 않으며 결제 상태도 바꾸지 않는다")
    void recordsBeforeCanceling() {
        Map<String, Object> saved = fixture.abnormalCancel(paymentId);
        assertThat(saved)
                .containsEntry("result", "PENDING")
                .containsEntry("amount", 2100)
                .containsEntry("tenant_id", "001")
                .containsEntry("cancel_requested_at", null);
        assertThat(sinceStart(saved, "detected_at")).isEqualTo(Duration.ofMinutes(11));
        assertThat(fixture.payment(paymentId)).containsEntry("status", "FAILED").containsEntry("late_check_at", null);
        assertThat(alerts()).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-07 E2 카드 결제액 전부를 저장한 번호로 취소하고, 취소되면 ROOT에 한 번 알린다. 환불로 남기지 않는다")
    void cancels() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenReturn(CardCancelResult.CANCELED);

        checkCardCancels.execute();
        checkCardCancels.execute();

        verify(simulator, times(1)).requestCancel(cancelId(), paymentId, 2100);
        assertThat(fixture.abnormalCancel(paymentId))
                .containsEntry("result", "CANCELED")
                .containsEntry("next_check_at", null);
        assertThat(fixture.histories("ABNORMAL_CANCEL", paymentId))
                .containsExactly(">PENDING SYSTEM", "PENDING>CANCELED SYSTEM");
        assertThat(alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.messageKey()).isEqualTo(paymentId);
            assertThat(alert.payload().get("causeId").asString()).isEqualTo("PAY_ABNORMAL_CANCELED:" + paymentId);
            assertThat(alert.payload().get("params").get("amount").asInt()).isEqualTo(2100);
            assertThat(alert.payload().get("params").has("declineReason")).isFalse();
        });
        assertThat(fixture.payment(paymentId)).containsEntry("status", "FAILED");
        assertThat(fixture.count("refund")).isZero();
        assertThat(fixture.events("EV-PAY-02")).isEmpty();
        assertThat(fixture.closedEvents()).hasSize(1);
    }

    @Test
    @DisplayName("D-PAY-16·21 취소가 거절되면 사유와 함께 남기고 ROOT에 알리며, 다시 요청하지 않는다")
    void rejects() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt()))
                .thenReturn(CardCancelResult.declined(DeclineReason.ANOMALY));

        checkCardCancels.execute();
        clock.advance(Duration.ofDays(1));
        checkCardCancels.execute();

        verify(simulator, times(1)).requestCancel(anyString(), anyString(), anyInt());
        assertThat(fixture.abnormalCancel(paymentId))
                .containsEntry("result", "REJECTED")
                .containsEntry("decline_reason", "ANOMALY");
        assertThat(alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("PAY_ABNORMAL_CANCEL_REJECTED");
            assertThat(alert.payload().get("params").get("declineReason").asString())
                    .isEqualTo("ANOMALY");
        });
        assertThat(fixture.events("EV-PAY-03")).isEmpty();
    }

    @Test
    @DisplayName("D-PAY-20 결과를 모르면 같은 번호로 확인을 이어 가고 10회를 넘으면 한 번 알리며, 확정되면 따로 알린다")
    void alertsUnresolvedOnce() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenReturn(CardCancelResult.UNKNOWN);
        when(simulator.findCancel(cancelId())).thenReturn(CardCancelResult.UNKNOWN);

        for (int check = 1; check <= 12; check++) {
            moveToNextCheck();
            checkCardCancels.execute();
            assertThat(alerts()).as("%d회", check).hasSize(check > 10 ? 1 : 0);
        }
        when(simulator.findCancel(cancelId())).thenReturn(CardCancelResult.CANCELED);
        moveToNextCheck();
        checkCardCancels.execute();

        verify(simulator, times(1)).requestCancel(anyString(), anyString(), anyInt());
        assertThat(alerts())
                .extracting(alert -> alert.payload().get("alertType").asString())
                .containsExactly("PAY_ABNORMAL_CANCEL_UNRESOLVED", "PAY_ABNORMAL_CANCELED");
        assertThat(alerts().getFirst().payload().get("params").get("checkCount").asInt())
                .isEqualTo(11);
    }

    @Test
    @DisplayName("D-PAY-20 확인을 몇 번 못 했어도 늦은 승인을 발견한 뒤 20분이 지나면 알린다")
    void alertsAfterTwentyMinutes() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenReturn(CardCancelResult.UNKNOWN);
        when(simulator.findCancel(cancelId())).thenReturn(CardCancelResult.UNKNOWN);

        clock.advance(Duration.ofSeconds(1199));
        checkCardCancels.execute();
        assertThat(alerts()).isEmpty();

        clock.advance(Duration.ofMinutes(1));
        checkCardCancels.execute();
        assertThat(alerts())
                .singleElement()
                .satisfies(alert -> assertThat(alert.payload().get("alertType").asString())
                        .isEqualTo("PAY_ABNORMAL_CANCEL_UNRESOLVED"));
    }

    @Test
    @DisplayName("F-PAY-07 E2 답을 받지 못한 취소의 기록이 없으면 1분 뒤 같은 번호로 다시 요청한다")
    void requestsAgainWhenNotFound() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt()))
                .thenReturn(CardCancelResult.UNKNOWN, CardCancelResult.CANCELED);
        when(simulator.findCancel(cancelId())).thenReturn(CardCancelResult.NOT_FOUND);

        checkCardCancels.execute();
        assertThat(sinceStart(fixture.abnormalCancel(paymentId), "cancel_requested_at"))
                .isEqualTo(Duration.ofMinutes(11));
        moveToNextCheck();
        checkCardCancels.execute();

        verify(simulator, times(2)).requestCancel(cancelId(), paymentId, 2100);
        assertThat(sinceStart(fixture.abnormalCancel(paymentId), "cancel_requested_at"))
                .isEqualTo(Duration.ofMinutes(12));
        assertThat(fixture.abnormalCancel(paymentId)).containsEntry("result", "CANCELED");
        assertThat(alerts()).hasSize(1);
    }

    @RepeatedTest(5)
    @DisplayName("NF-PAY-02 두 pod가 이상 취소를 함께 처리해도 취소 요청과 경보는 한 번만 나간다")
    void cancelsOnce() {
        when(simulator.requestCancel(anyString(), anyString(), anyInt())).thenReturn(CardCancelResult.CANCELED);

        assertThat(ConcurrentCalls.twice(() -> {
                    checkCardCancels.execute();
                    return true;
                }))
                .allSatisfy(outcome -> assertThat(outcome.error()).isNull());

        verify(simulator, times(1)).requestCancel(anyString(), anyString(), anyInt());
        assertThat(alerts()).hasSize(1);
    }

    private String cancelId() {
        return (String) fixture.abnormalCancel(paymentId).get("cancel_id");
    }

    private void moveToNextCheck() {
        Timestamp next = (Timestamp) fixture.abnormalCancel(paymentId).get("next_check_at");
        clock.moveTo(next.toInstant().atZone(clock.getZone()));
    }

    private List<OutboxEvents.Saved> alerts() {
        return fixture.events("EV-COM-01");
    }
}
