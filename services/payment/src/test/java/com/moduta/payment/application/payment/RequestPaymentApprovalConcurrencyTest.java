package com.moduta.payment.application.payment;

import static com.moduta.payment.PaymentTestConfig.approval;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.MockCard;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

/** 두 pod에 함께 온 승인 요청과 화면 취소. */
@PaymentTest
class RequestPaymentApprovalConcurrencyTest {

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    MileagePort mileage;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    PaymentFixture fixture;

    @BeforeEach
    void answers() {
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(MileageHoldResult.HELD);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.APPROVED);
    }

    @RepeatedTest(10)
    @DisplayName("NF-PAY-02 승인 요청이 함께 와도 카드 승인은 한 번만 보내고 결제는 한 번만 끝난다")
    void approvesOnce() {
        String paymentId = fixture.addPending(3000, 1000);

        List<Outcome<MyPaymentResult>> outcomes = ConcurrentCalls.twice(
                () -> requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE)));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .contains("SUCCEEDED");
        verify(simulator).requestApproval(paymentId, 3000, MockCard.APPROVE);
        assertThat(fixture.payment(paymentId)).containsEntry("status", "SUCCEEDED");
        assertThat(fixture.histories(paymentId)).hasSize(3);
        assertThat(fixture.closedEvents()).hasSize(1);
        // 마지막으로 받은 차수가 승인된 차수다
        assertThat(fixture.closedEvents()
                        .getFirst()
                        .payload()
                        .get("mileageLastSeq")
                        .asLong())
                .isEqualTo(fixture.payment(paymentId).get("request_seq"));
    }

    /** 취소가 할 일이 적어 거의 늘 먼저 끝난다. 승인이 먼저인 때는 다음 시험이 본다. */
    @RepeatedTest(20)
    @DisplayName("F-PAY-02 승인 요청과 취소가 함께 오면 하나로만 끝난다. 취소로 끝난 결제에는 카드 승인을 보내지 않는다")
    void acceptsOrCancels() {
        String paymentId = fixture.addPending(4000);

        List<Outcome<MyPaymentResult>> outcomes = ConcurrentCalls.together(
                () -> requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE)),
                () -> cancelPayment.execute(paymentId, "U1"));

        endedOnce(paymentId, outcomes);
    }

    @RepeatedTest(20)
    @DisplayName("F-PAY-02 E2 승인 중으로 바꾸는 순간에 취소가 와도 하나로만 끝난다. 카드 승인을 보낸 결제를 취소로 덮지 않는다")
    void startsApprovalOrCancels() {
        String paymentId = fixture.addPending(4000);
        CountDownLatch held = new CountDownLatch(1);
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenAnswer(call -> {
                    held.countDown();
                    return MileageHoldResult.HELD;
                });

        List<Outcome<MyPaymentResult>> outcomes = ConcurrentCalls.together(
                () -> requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE)), () -> {
                    assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
                    return cancelPayment.execute(paymentId, "U1");
                });

        endedOnce(paymentId, outcomes);
    }

    /** 승인 요청(앞)과 취소(뒤) 가운데 어느 쪽이 먼저였든 지켜야 하는 것. */
    private void endedOnce(String paymentId, List<Outcome<MyPaymentResult>> outcomes) {
        String status = (String) fixture.payment(paymentId).get("status");
        assertThat(status).isIn("SUCCEEDED", "CANCELED");
        assertThat(outcomes.getFirst().error()).isNull();
        assertThat(Objects.requireNonNull(outcomes.getFirst().value()).getStatus())
                .isEqualTo(status);
        verify(simulator, times(status.equals("SUCCEEDED") ? 1 : 0)).requestApproval(anyString(), anyInt(), any());
        if (outcomes.getLast().error() == null) {
            assertThat(Objects.requireNonNull(outcomes.getLast().value()).getStatus())
                    .isEqualTo(status);
        } else {
            assertThat(status).isEqualTo("SUCCEEDED");
            assertThat(outcomes.getLast().error())
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_APPROVAL_IN_PROGRESS));
        }
        assertThat(fixture.closedEvents()).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-PAY-02 취소가 함께 두 번 와도 한 번만 끝내고 둘 다 사용자 취소를 답한다")
    void cancelsOnce() {
        String paymentId = fixture.addPending(4000);

        List<Outcome<MyPaymentResult>> outcomes = ConcurrentCalls.twice(() -> cancelPayment.execute(paymentId, "U1"));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .containsOnly("CANCELED");
        assertThat(fixture.histories(paymentId)).hasSize(2);
        assertThat(fixture.closedEvents()).hasSize(1);
    }
}
