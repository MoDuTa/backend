package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.pass.PurchasePassTest.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.copy.ApplyTenantStatus;
import com.moduta.billing.application.pass.dto.PurchasePassResult;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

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
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    TransactionTemplate transaction;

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
    @DisplayName("API-BIL-02 응답을 만드는 사이 결제가 성공으로 끝나도 완료된 주문에만 이용권 번호를 준다")
    void answersOrderAndPassTogether() {
        purchasePass.execute(command("K1", 12).build());
        String orderId =
                (String) fixture.row("SELECT order_id FROM purchase_order").get("order_id");
        CountDownLatch isPassLocked = new CountDownLatch(1);

        List<Outcome<PurchasePassResult>> outcomes = ConcurrentCalls.together(
                () -> {
                    isPassLocked.await();
                    return purchasePass.execute(command("K1", 12).build());
                },
                () -> transaction.execute(tx -> {
                    // 이용권을 읽으려는 응답을 세워 두고 그사이 결제 결과를 반영한다
                    jdbc.sql("LOCK TABLE pass IN ACCESS EXCLUSIVE MODE").update();
                    isPassLocked.countDown();
                    waitUntilSomeoneIsBlocked();
                    applyPaymentResult.execute(ApplyPaymentResultTest.succeeded(orderId));
                    return null;
                }));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        PurchasePassResult answered = Objects.requireNonNull(outcomes.getFirst().value());
        assertThat(answered.getPassId() != null)
                .as("상태 %s, 이용권 %s", answered.getStatus(), answered.getPassId())
                .isEqualTo("COMPLETED".equals(answered.getStatus()));
        assertThat(fixture.count("pass")).isOne();
    }

    @Test
    @DisplayName("F-BIL-02 3단계 결제 결과가 먼저 반영된 뒤에 늦게 온 결제 생성의 답은 완료된 주문을 바꾸지 않는다")
    void keepsResultAgainstLateAnswer() {
        for (PaymentPort.Creation late :
                List.of(new PaymentPort.Created("PAY-1"), new PaymentPort.Rejected(), new PaymentPort.Unconfirmed())) {
            jdbc.sql("DELETE FROM pass").update();
            jdbc.sql("DELETE FROM purchase_order").update();
            fixture.addPendingOrder("O1", "U1", "001", null, false);
            // when은 앞에서 정한 답을 한 번 실행해, 결제를 요청하기도 전에 주문을 완료한다
            doAnswer(call -> {
                        assertThat(fixture.row("SELECT * FROM purchase_order"))
                                .as("늦은 답 %s를 받기 전", late)
                                .containsEntry("status", "PENDING");
                        applyPaymentResult.execute(ApplyPaymentResultTest.succeeded("O1"));
                        return late;
                    })
                    .when(payments)
                    .createForPass(any(), any(), any(), anyInt());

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

    @Test
    @DisplayName("F-BIL-02 3단계 다른 요청이 결제 번호를 저장한 뒤에 늦게 온 거절이나 무응답은 결제 대기 주문을 바꾸지 않는다")
    void keepsPaymentIdAgainstLateAnswer() {
        for (PaymentPort.Creation late : List.of(new PaymentPort.Rejected(), new PaymentPort.Unconfirmed())) {
            jdbc.sql("DELETE FROM purchase_order").update();
            fixture.addPendingOrder("O1", "U1", "001", null, false);
            when(payments.createForPass(any(), any(), any(), anyInt()))
                    .thenAnswer(call -> {
                        requestOrderPayment.execute("O1");
                        return late;
                    })
                    .thenReturn(new PaymentPort.Created("PAY-1"));

            requestOrderPayment.execute("O1");

            assertThat(fixture.row("SELECT * FROM purchase_order"))
                    .containsEntry("status", "PENDING")
                    .containsEntry("payment_id", "PAY-1")
                    .containsEntry("is_delay_guided", false);
        }
    }

    @Test
    @DisplayName("F-BIL-02 E2·D-BIL-47 거절의 답을 기다리는 동안 다른 요청이 확인 중으로 안내했어도 취소를 알린다")
    void alertsRejectionGuidedMeanwhile() {
        fixture.addPendingOrder("O1", "U1", "001", null, false);
        when(payments.createForPass(any(), any(), any(), anyInt()))
                .thenAnswer(call -> {
                    requestOrderPayment.execute("O1");
                    return new PaymentPort.Rejected();
                })
                .thenReturn(new PaymentPort.Unconfirmed());

        requestOrderPayment.execute("O1");

        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("status", "CANCELED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .singleElement()
                .satisfies(alert ->
                        assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_PAYMENT_FAILED"));
    }

    @Test
    @DisplayName("F-BIL-18 1단계·D-BIL-20 발급하는 동안 운영 중지가 적용돼도 그 회원의 안내가 빠지지 않는다")
    void alertsWhenPausedTogether() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
        CountDownLatch isPausing = new CountDownLatch(1);

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> transaction.execute(tx -> {
                    pause();
                    isPausing.countDown();
                    waitUntilSomeoneIsBlocked();
                    return true;
                }),
                () -> {
                    isPausing.await();
                    applyPaymentResult.execute(ApplyPaymentResultTest.succeeded("O1"));
                    return true;
                });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .singleElement()
                .satisfies(alert ->
                        assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_TENANT_PAUSED"));
    }

    private void pause() {
        applyTenantStatus.execute(TenantStatusUpdate.fromEvent(
                "001", "APPLY", 5L, TenantStatusUpdate.applied(5L, "PAUSED", START, false), null));
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }
}
