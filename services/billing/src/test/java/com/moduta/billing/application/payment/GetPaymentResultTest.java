package com.moduta.billing.application.payment;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.payment.PaymentResults.arrears;
import static com.moduta.billing.application.payment.PaymentResults.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.verifyNoInteractions;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.arrears.ApplyArrearsPaymentResult;
import com.moduta.billing.application.pass.ApplyPaymentResult;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand.Item;
import com.moduta.billing.application.payment.dto.GetPaymentResultQuery;
import com.moduta.billing.application.payment.dto.GetPaymentResultQuery.GetPaymentResultQueryBuilder;
import com.moduta.billing.application.payment.dto.PaymentApplyStatus;
import com.moduta.billing.application.payment.dto.PaymentResult;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class GetPaymentResultTest {

    @Autowired
    GetPaymentResult getPaymentResult;

    @Autowired
    ApplyPaymentResult applyPaymentResult;

    @Autowired
    ApplyArrearsPaymentResult applyArrearsPaymentResult;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Test
    @DisplayName("F-BIL-08 결제 번호를 받지 못한 구매는 주문 번호로 찾고, 상품 이름과 함께 확인 중으로 답한다")
    void answersCheckingOrder() {
        fixture.addPendingOrder("O1", "U1", "001", null, true);

        assertThat(get(query().orderId("O1")))
                .usingRecursiveComparison()
                .isEqualTo(PaymentResult.builder()
                        .sourceType("PASS_PURCHASE")
                        .sourceId("O1")
                        .applyStatus(PaymentApplyStatus.CHECKING)
                        .productName("30일권")
                        .isRentalRestricted(false)
                        .build());
        verifyNoInteractions(payments);
    }

    @Test
    @DisplayName("F-BIL-08 반영한 구매는 주문 번호로도 결제 번호로도 발급한 이용권을 답한다")
    void answersAppliedOrder() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        applyPaymentResult.execute(order("O1", "U1", "SUCCEEDED"));
        String passId = fixture.texts("SELECT pass_id FROM pass").getFirst();

        PaymentResult result = get(query().paymentId("PAY-O1"));

        assertThat(result.getApplyStatus()).isEqualTo(PaymentApplyStatus.APPLIED);
        assertThat(result.getPaymentId()).isEqualTo("PAY-O1");
        assertThat(result.getPassId()).isEqualTo(passId);
        assertThat(result.getPaidArrearsCount()).isNull();
        assertThat(get(query().orderId("O1"))).usingRecursiveComparison().isEqualTo(result);
    }

    @Test
    @DisplayName("F-BIL-08·D-BIL-58 취소된 구매도 상품 이름을 답하고, 미납이 있으면 대여 제한 중으로 답한다")
    void answersEndedOrder() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        fixture.addArrears("A1", "U1", "002", 1_000);
        applyPaymentResult.execute(order("O1", "U1", "FAILED"));

        PaymentResult result = get(query().orderId("O1"));

        assertThat(result.getApplyStatus()).isEqualTo(PaymentApplyStatus.ENDED);
        assertThat(result.getProductName()).isEqualTo("30일권");
        assertThat(result.getPassId()).isNull();
        assertThat(result.getIsRentalRestricted()).isTrue();
    }

    @Test
    @DisplayName("F-BIL-08 납부 시도는 반영하기 전에는 0건, 반영한 뒤에는 그 시도에서 납부한 건수와 풀린 대여 제한을 답한다")
    void answersArrearsPayment() {
        addArrearsPayment();
        assertThat(get(query().arrearsPaymentId("Q1")))
                .usingRecursiveComparison()
                .isEqualTo(PaymentResult.builder()
                        .sourceType("ARREARS_PAYMENT")
                        .sourceId("Q1")
                        .applyStatus(PaymentApplyStatus.CHECKING)
                        .paymentId("PAY-Q1")
                        .paidArrearsCount(0)
                        .isRentalRestricted(true)
                        .build());

        applyArrearsPaymentResult.execute(arrears("Q1", "U1", "SUCCEEDED"));

        PaymentResult result = get(query().paymentId("PAY-Q1"));
        assertThat(result.getSourceId()).isEqualTo("Q1");
        assertThat(result.getApplyStatus()).isEqualTo(PaymentApplyStatus.APPLIED);
        assertThat(result.getPaidArrearsCount()).isOne();
        assertThat(result.getIsRentalRestricted()).isFalse();
    }

    @Test
    @DisplayName("F-BIL-08 결제하지 않은 무료 이용권 주문은 결제 번호 없이 발급한 이용권을 답한다")
    void answersFreeOrder() {
        fixture.addPass("P1", "U1", "001");

        PaymentResult result = get(query().orderId("O-P1"));

        assertThat(result.getApplyStatus()).isEqualTo(PaymentApplyStatus.APPLIED);
        assertThat(result.getPaymentId()).isNull();
        assertThat(result.getPassId()).isEqualTo("P1");
    }

    @Test
    @DisplayName("F-BIL-08 미납 여럿을 담은 납부 시도는 함께 납부한 건수를 답한다")
    void countsPaidArrears() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addArrears("A2", "U1", "001", 2_000);
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-Q1", false, "A1", "A2");
        applyArrearsPaymentResult.execute(ApplyPaymentResultCommand.of(
                "PAY-Q1",
                "Q1",
                "U1",
                "001",
                "SUCCEEDED",
                START,
                List.of(new Item("ITEM-1", "ARREARS", "A1", 3_000), new Item("ITEM-2", "ARREARS", "A2", 2_000))));

        assertThat(get(query().arrearsPaymentId("Q1")).getPaidArrearsCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-BIL-08 성립하지 않은 납부 시도는 0건으로 종료를 답하고, 그 뒤 새로 낸 시도의 결과를 섞지 않는다")
    void answersOwnAttemptOnly() {
        addArrearsPayment();
        applyArrearsPaymentResult.execute(arrears("Q1", "U1", "EXPIRED"));
        fixture.addArrearsPayment("Q2", "U1", "001", "PAY-Q2", false, "A-Q1");

        PaymentResult ended = get(query().arrearsPaymentId("Q1"));

        assertThat(ended.getApplyStatus()).isEqualTo(PaymentApplyStatus.ENDED);
        assertThat(ended.getPaidArrearsCount()).isZero();
        assertThat(ended.getIsRentalRestricted()).isTrue();
        assertThat(get(query().arrearsPaymentId("Q2")).getApplyStatus()).isEqualTo(PaymentApplyStatus.CHECKING);
    }

    @Test
    @DisplayName("API-BIL-10 없는 번호와 다른 회원의 번호는 같은 404로 답한다")
    void hidesOthers() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-O1", false);
        addArrearsPayment();

        for (GetPaymentResultQueryBuilder query : new GetPaymentResultQueryBuilder[] {
            query().userId("U9").orderId("O1"),
            query().userId("U9").paymentId("PAY-O1"),
            query().userId("U9").arrearsPaymentId("Q1"),
            query().userId("U9").paymentId("PAY-Q1"),
            query().orderId("Q1"),
            query().arrearsPaymentId("O1"),
            query().paymentId("PAY-9")
        }) {
            assertThatExceptionOfType(BusinessException.class)
                    .isThrownBy(() -> get(query))
                    .satisfies(error ->
                            assertThat(error.getErrorCode()).isEqualTo(BillingErrorCode.BIL_ATTEMPT_NOT_FOUND));
        }
    }

    private void addArrearsPayment() {
        fixture.addArrears("A-Q1", "U1", "001", 3_000);
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-Q1", false, "A-Q1");
    }

    private PaymentResult get(GetPaymentResultQueryBuilder query) {
        return getPaymentResult.execute(query.build());
    }

    private static GetPaymentResultQueryBuilder query() {
        return GetPaymentResultQuery.builder().userId("U1");
    }
}
