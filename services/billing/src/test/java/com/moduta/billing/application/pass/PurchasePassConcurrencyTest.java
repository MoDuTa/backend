package com.moduta.billing.application.pass;

import static com.moduta.billing.application.pass.PurchasePassTest.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.PurchasePassResult;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 두 pod에 함께 온 구매 요청과 결제 결과. */
@BillingTest
class PurchasePassConcurrencyTest {

    @Autowired
    PurchasePass purchasePass;

    @Autowired
    RequestOrderPayment requestOrderPayment;

    @Autowired
    ApplyPaymentResult applyPaymentResult;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void sellPass() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPolicy("001", 12, 30_000, true);
        when(payments.createForPass(any(), any(), any(), anyInt())).thenReturn(new PaymentPort.Created("PAY-1"));
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-02 A1 처음 사는 회원의 같은 요청이 함께 와도 주문은 하나이고 둘 다 같은 주문을 받는다")
    void ordersOnce() {
        List<Outcome<PurchasePassResult>> outcomes = ConcurrentCalls.twice(
                () -> purchasePass.execute(command("K1", 12).build()));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        List<PurchasePassResult> results = outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .toList();
        assertThat(results).extracting(PurchasePassResult::isCreated).containsExactlyInAnyOrder(true, false);
        assertThat(results)
                .extracting(PurchasePassResult::getOrderId)
                .containsOnly(results.getFirst().getOrderId());
        assertThat(results).extracting(PurchasePassResult::getPaymentId).containsOnly("PAY-1");
        assertThat(fixture.count("purchase_order")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-02 E1 같은 지자체의 다른 구매 요청이 함께 오면 하나만 주문하고 다른 쪽은 진행 중인 구매로 거절한다")
    void ordersOneOfTwo() {
        List<Outcome<PurchasePassResult>> outcomes = ConcurrentCalls.together(
                () -> purchasePass.execute(command("K1", 12).build()),
                () -> purchasePass.execute(command("K2", 12).build()));

        assertThat(outcomes).filteredOn(outcome -> outcome.error() == null).hasSize(1);
        assertThat(outcomes)
                .extracting(Outcome::error)
                .filteredOn(Objects::nonNull)
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(BillingErrorCode.BIL_ORDER_PENDING));
        assertThat(fixture.count("purchase_order")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-18 1단계 같은 성공이 이벤트와 결제 생성 응답으로 함께 와도 이용권은 한 장이고 알림도 한 번이다")
    void issuesOnce() {
        fixture.addPendingOrder("O1", "U1", "001", null, true);
        when(payments.createForPass(any(), any(), any(), anyInt()))
                .thenReturn(new PaymentPort.Closed(ApplyPaymentResultTest.succeeded("O1")));

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(() -> requestOrderPayment.execute("O1"), () -> {
            applyPaymentResult.execute(ApplyPaymentResultTest.succeeded("O1"));
            return true;
        });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.count("pass")).isOne();
        assertThat(fixture.count("ops_case")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-02 3단계 결제 결과가 먼저 반영된 뒤에 늦게 온 결제 생성의 답은 완료된 주문을 바꾸지 않는다")
    void keepsResultAgainstLateAnswer() {
        for (PaymentPort.Creation late :
                List.of(new PaymentPort.Created("PAY-1"), new PaymentPort.Rejected(), new PaymentPort.Unconfirmed())) {
            jdbc.sql("DELETE FROM pass").update();
            jdbc.sql("DELETE FROM purchase_order").update();
            fixture.addPendingOrder("O1", "U1", "001", null, false);
            when(payments.createForPass(any(), any(), any(), anyInt())).thenAnswer(call -> {
                applyPaymentResult.execute(ApplyPaymentResultTest.succeeded("O1"));
                return late;
            });

            requestOrderPayment.execute("O1");

            assertThat(fixture.row("SELECT * FROM purchase_order"))
                    .containsEntry("status", "COMPLETED")
                    .containsEntry("payment_id", "PAY-1")
                    .containsEntry("cancel_reason", null)
                    .containsEntry("is_delay_guided", false)
                    .containsEntry("next_check_at", null);
            assertThat(fixture.count("pass")).isOne();
        }
    }
}
