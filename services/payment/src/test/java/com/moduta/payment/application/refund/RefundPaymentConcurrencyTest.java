package com.moduta.payment.application.refund;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.refund.dto.RefundPaymentCommand;
import com.moduta.payment.application.refund.dto.RefundPaymentResult;
import com.moduta.payment.domain.PaymentErrorCode;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

/** 두 pod에 함께 온 환불 요청. */
@PaymentTest
class RefundPaymentConcurrencyTest {

    @Autowired
    RefundPayment refundPayment;

    @Autowired
    PaymentFixture fixture;

    @RepeatedTest(10)
    @DisplayName("NF-PAY-02 같은 환불 사유 번호가 함께 와도 환불은 하나만 생기고 잔액도 한 번만 줄어든다")
    void createsOnce() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);

        List<RefundPaymentResult> results = values(ConcurrentCalls.twice(refund("R1", paymentId, 1000)));

        assertThat(results).extracting(RefundPaymentResult::isCreated).containsExactlyInAnyOrder(true, false);
        assertThat(results)
                .extracting(result -> result.getRefund().getRefundId())
                .containsOnly(results.getFirst().getRefund().getRefundId());
        assertThat(fixture.count("refund")).isEqualTo(1);
        assertThat(fixture.refunded(paymentId)).isEqualTo("300/700");
    }

    @RepeatedTest(10)
    @DisplayName("D-PAY-17 같은 항목의 환불이 함께 와도 합계가 항목 금액을 넘지 않는다")
    void doesNotExceedBalance() {
        String paymentId = fixture.addSucceeded("S1", 900, 2100);

        List<Outcome<RefundPaymentResult>> outcomes =
                ConcurrentCalls.together(refund("R1", paymentId, 2000), refund("R2", paymentId, 2000));

        assertThat(outcomes).filteredOn(outcome -> outcome.error() == null).hasSize(1);
        assertThat(outcomes)
                .filteredOn(outcome -> outcome.error() != null)
                .singleElement()
                .satisfies(outcome -> assertThat(outcome.error())
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.getErrorCode())
                                        .isEqualTo(PaymentErrorCode.PAY_REFUND_EXCEEDS_BALANCE)));
        assertThat(fixture.refunded(paymentId)).isEqualTo("600/1400");
    }

    @RepeatedTest(10)
    @DisplayName("ERD 3.2 잔액 안에서 겹친 두 환불은 모두 접수하고, 나중 것은 바뀐 잔액으로 다시 나눈다")
    void recalculatesOnConflict() {
        String paymentId = fixture.addSucceeded("S1", 2999, 1);

        List<RefundPaymentResult> results =
                values(ConcurrentCalls.together(refund("R1", paymentId, 1), refund("R2", paymentId, 1)));

        assertThat(results)
                .extracting(result -> result.getRefund().getCardCancelAmount())
                .containsExactlyInAnyOrder(1, 0);
        assertThat(fixture.refunded(paymentId)).isEqualTo("1/1");
    }

    private Callable<RefundPaymentResult> refund(String reasonId, String paymentId, int amount) {
        RefundPaymentCommand command = RefundPaymentCommand.builder()
                .refundReasonId(reasonId)
                .paymentId(paymentId)
                .paymentItemId(fixture.itemId(paymentId))
                .amount(amount)
                .build();
        return () -> refundPayment.execute(command);
    }

    private static List<RefundPaymentResult> values(List<Outcome<RefundPaymentResult>> outcomes) {
        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        return outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .toList();
    }
}
