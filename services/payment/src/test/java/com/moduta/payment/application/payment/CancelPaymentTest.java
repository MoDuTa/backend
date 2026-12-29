package com.moduta.payment.application.payment;

import static com.moduta.payment.PaymentTestConfig.START;
import static com.moduta.payment.PaymentTestConfig.approval;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.MockCard;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@PaymentTest
class CancelPaymentTest {

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    MileagePort mileage;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    PaymentFixture fixture;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("F-PAY-02 기본 흐름 결제 대기를 사용자 취소로 끝내고 나누지 않은 금액을 비운 EV-PAY-01을 보낸다")
    void cancels() {
        String paymentId = fixture.addPending(3000, 1000);
        clock.advance(Duration.ofSeconds(90));

        MyPaymentResult result = cancelPayment.execute(paymentId, "U1");

        assertThat(result.getStatus()).isEqualTo("CANCELED");
        assertThat(result.getClosedAt()).isEqualTo(START.plusSeconds(90));
        assertThat(fixture.histories(paymentId)).containsExactly(">PENDING BILLING", "PENDING>CANCELED CITIZEN U1");
        assertThat(fixture.closedEvents()).hasSize(1);
        JsonNode payload = fixture.closedEvents().getFirst().payload();
        assertThat(payload.get("status").asString()).isEqualTo("CANCELED");
        assertThat(payload.get("closedAt").asString()).isEqualTo("2026-12-19T10:01:30+09:00");
        assertThat(payload.get("mileageLastSeq").isNull()).isTrue();
        assertThat(payload.get("items").get(0).get("cardAmount").isNull()).isTrue();
        assertThat(payload.get("items").get(0).get("mileageAmount").isNull()).isTrue();
    }

    @Test
    @DisplayName("F-PAY-02 2단계 보류를 요청한 적이 있으면 답을 받지 못했어도 마일리지 마지막 차수를 담는다")
    void cancelsAfterHold() {
        String paymentId = fixture.addPending(4000);
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(MileageHoldResult.UNAVAILABLE);
        requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));

        assertThat(cancelPayment.execute(paymentId, "U1").getStatus()).isEqualTo("CANCELED");

        assertThat(fixture.closedEvents()
                        .getFirst()
                        .payload()
                        .get("mileageLastSeq")
                        .asLong())
                .isOne();
    }

    @Test
    @DisplayName("F-PAY-02 유효 시각이 지났어도 아직 만료로 끝내지 않은 결제는 취소한다")
    void cancelsAfterExpiry() {
        String paymentId = fixture.addPending(4000);
        clock.advance(Duration.ofMinutes(4));

        assertThat(cancelPayment.execute(paymentId, "U1").getStatus()).isEqualTo("CANCELED");
    }

    @Test
    @DisplayName("F-PAY-02 E1 없는 결제와 다른 회원의 결제는 찾을 수 없다고 거절한다")
    void rejectsOthers() {
        String paymentId = fixture.addPending(4000);

        rejected("없는 번호", "U1", PaymentErrorCode.PAY_PAYMENT_NOT_FOUND);
        rejected(paymentId, "U2", PaymentErrorCode.PAY_PAYMENT_NOT_FOUND);

        assertThat(fixture.payment(paymentId)).containsEntry("status", "PENDING");
        assertThat(fixture.closedEvents()).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-02 E2 승인 중이면 취소하지 않고 결과를 기다리라고 거절한다")
    void rejectsApproving() {
        String paymentId = fixture.addPending(4000);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.UNKNOWN);
        requestPaymentApproval.execute(approval(paymentId, 0, MockCard.NO_RESPONSE_APPROVE));

        rejected(paymentId, "U1", PaymentErrorCode.PAY_APPROVAL_IN_PROGRESS);

        assertThat(fixture.payment(paymentId)).containsEntry("status", "APPROVING");
        assertThat(fixture.closedEvents()).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-02 E3 이미 끝난 결제는 바꾸지 않고 지금 상태를 답한다. 취소를 두 번 눌러도 이벤트는 하나다")
    void answersClosed() {
        String paymentId = fixture.addPending(4000);
        cancelPayment.execute(paymentId, "U1");
        clock.advance(Duration.ofMinutes(1));

        MyPaymentResult again = cancelPayment.execute(paymentId, "U1");

        assertThat(again.getStatus()).isEqualTo("CANCELED");
        assertThat(again.getClosedAt()).isEqualTo(START);
        assertThat(fixture.histories(paymentId)).hasSize(2);
        assertThat(fixture.closedEvents()).hasSize(1);
    }

    private void rejected(String paymentId, String userId, PaymentErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> cancelPayment.execute(paymentId, userId))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
