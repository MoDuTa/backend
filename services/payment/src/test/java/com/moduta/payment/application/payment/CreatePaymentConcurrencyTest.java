package com.moduta.payment.application.payment;

import static com.moduta.payment.PaymentTestConfig.arrears;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.payment.dto.CreatePaymentResult;
import com.moduta.payment.domain.PaymentErrorCode;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

/** 두 pod에 함께 온 생성 요청. */
@PaymentTest
class CreatePaymentConcurrencyTest {

    @Autowired
    CreatePayment createPayment;

    @Autowired
    PaymentFixture fixture;

    @RepeatedTest(10)
    @DisplayName("NF-PAY-02 같은 생성 요청이 함께 와도 결제는 하나이고 둘 다 같은 결제 번호를 받는다")
    void createsOnce() {
        List<Outcome<CreatePaymentResult>> outcomes =
                ConcurrentCalls.twice(() -> createPayment.execute(arrears("S1", 3000, 1000)));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).isCreated())
                .containsExactlyInAnyOrder(true, false);
        assertThat(outcomes.stream()
                        .map(outcome -> Objects.requireNonNull(outcome.value())
                                .getPayment()
                                .getPaymentId())
                        .distinct())
                .hasSize(1);
        assertThat(outcomes)
                .allSatisfy(outcome -> assertThat(Objects.requireNonNull(outcome.value())
                                .getPayment()
                                .getItems())
                        .hasSize(2));
        assertThat(fixture.count("payment")).isOne();
        assertThat(fixture.count("payment_item")).isEqualTo(2);
        assertThat(fixture.count("status_history")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-PAY-05 E1 같은 원 업무 번호에 다른 금액이 함께 오면 먼저 저장한 쪽만 만들고 다른 쪽은 거절한다")
    void rejectsDifferentContent() {
        List<Outcome<CreatePaymentResult>> outcomes = ConcurrentCalls.together(
                () -> createPayment.execute(arrears("S1", 3000)), () -> createPayment.execute(arrears("S1", 1000)));

        assertThat(outcomes).filteredOn(outcome -> outcome.error() == null).hasSize(1);
        assertThat(outcomes)
                .extracting(Outcome::error)
                .filteredOn(Objects::nonNull)
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_SOURCE_CONFLICT));
        assertThat(fixture.count("payment")).isOne();
        assertThat(fixture.count("payment_item")).isOne();
    }
}
