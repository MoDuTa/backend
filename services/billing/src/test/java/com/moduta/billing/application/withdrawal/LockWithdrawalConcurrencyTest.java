package com.moduta.billing.application.withdrawal;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.withdrawal.LockWithdrawalTest.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.MarkPassUsage;
import com.moduta.billing.application.pass.PurchasePass;
import com.moduta.billing.application.pass.dto.MarkPassUsageCommand;
import com.moduta.billing.application.pass.dto.PurchasePassCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 탈퇴 잠금이 구매, 이용권 사용 표시, 다른 탈퇴 요청과 두 pod에서 겹칠 때. */
@BillingTest
class LockWithdrawalConcurrencyTest {

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    PurchasePass purchasePass;

    @Autowired
    MarkPassUsage markPassUsage;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    TransactionTemplate transaction;

    /** 회원 행이 이미 있어야 기다림이 행 잠금에서 생긴다. 없으면 회원을 새로 넣는 쪽의 유일 키에서 기다린다. */
    @BeforeEach
    void sellPassToMember() {
        fixture.jdbc().sql("INSERT INTO member (user_id) VALUES ('U1')").update();
        fixture.addTenant("001", "ACTIVE");
        fixture.addPolicy("001", 12, 30_000, true);
        when(payments.createForPass(any(), any(), any(), anyInt())).thenReturn(new PaymentPort.Created("PAY-1"));
    }

    @RepeatedTest(10)
    @DisplayName("API-BIL-23 같은 요청이 함께 와도 한 번만 잠그고 둘 다 같은 답을 받는다")
    void locksOnce() {
        fixture.addPass("P1", "U1", "001");

        List<Outcome<LockWithdrawalResult>> outcomes =
                ConcurrentCalls.twice(() -> lockWithdrawal.execute(command("W1", START)));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()))
                .allSatisfy(result -> {
                    assertThat(result.getResult()).isEqualTo("LOCKED");
                    assertThat(result.getRemainingPassCount()).isOne();
                });
        assertThat(fixture.count("withdrawal_lock")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-13 2단계 billing에 기록이 없던 회원도 구매와 겹치면 둘 가운데 하나만 된다")
    void doesNotOverlapFirstPurchase() {
        fixture.jdbc().sql("DELETE FROM member").update();

        assertOnlyOneSucceeds();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-13 E2 두 탈퇴 요청이 함께 와도 나중에 접수한 요청만 잠근다")
    void keepsLaterRequest() {
        List<Outcome<LockWithdrawalResult>> outcomes = ConcurrentCalls.together(
                () -> lockWithdrawal.execute(command("W1", START)),
                () -> lockWithdrawal.execute(command("W2", START.plusMinutes(1))));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.texts("SELECT withdrawal_request_id FROM withdrawal_lock WHERE status = 'PROCESSING'"))
                .containsExactly("W2");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-13 2단계 구매와 겹치면 주문을 만들거나 잠그거나 둘 가운데 하나만 된다")
    void doesNotOverlapPurchase() {
        assertOnlyOneSucceeds();
    }

    private void assertOnlyOneSucceeds() {
        List<Outcome<String>> outcomes = ConcurrentCalls.together(
                () -> lockWithdrawal.execute(command("W1", START)).getResult(),
                () -> purchasePass.execute(purchase()).getResult());

        assertThat(outcomes.getFirst().error()).isNull();
        boolean isLocked = "LOCKED".equals(outcomes.getFirst().value());
        if (isLocked) {
            assertRejectedByWithdrawal(outcomes.getLast());
        } else {
            assertThat(outcomes.getFirst().value()).isEqualTo("BLOCKED");
            assertThat(outcomes.getLast().value()).isEqualTo("ORDERED");
        }
        assertThat(fixture.count("withdrawal_lock")).isEqualTo(isLocked ? 1 : 0);
        assertThat(fixture.count("purchase_order")).isEqualTo(isLocked ? 0 : 1);
    }

    @Test
    @DisplayName("F-BIL-13 2단계 잠그는 동안 온 구매는 기다렸다가 거절되고 주문을 만들지 않는다")
    void rejectsPurchaseWhileLocking() {
        assertRejectedByWithdrawal(callWhileLocking(() -> purchasePass.execute(purchase())));

        assertThat(fixture.count("purchase_order")).isZero();
    }

    @Test
    @DisplayName("F-BIL-13 2단계 잠그는 동안 온 이용권 사용 표시는 기다렸다가 거절되고 기록하지 않는다")
    void rejectsUsageWhileLocking() {
        fixture.addPass("P1", "U1", "001");

        assertRejectedByWithdrawal(callWhileLocking(() -> markPassUsage.execute(MarkPassUsageCommand.builder()
                .rentRequestId("RQ1")
                .userId("U1")
                .tenantId("001")
                .passId("P1")
                .build())));

        assertThat(fixture.count("pass_usage")).isZero();
    }

    @Test
    @DisplayName("F-BIL-13 E1 주문을 만드는 동안 온 잠금은 기다렸다가 그 주문을 보고 거절한다")
    void seesOrderBeingCreated() {
        CountDownLatch isOrdering = new CountDownLatch(1);

        List<Outcome<String>> outcomes = ConcurrentCalls.together(
                () -> transaction.execute(tx -> {
                    // 구매(F-BIL-02)와 같은 순서: 회원 행을 잡고 주문을 넣는다
                    fixture.row("SELECT * FROM member WHERE user_id = 'U1' FOR UPDATE");
                    fixture.addPendingOrder("O1", "U1", "001", null, false);
                    isOrdering.countDown();
                    waitUntilSomeoneIsBlocked();
                    return "ORDERED";
                }),
                () -> {
                    isOrdering.await();
                    return lockWithdrawal.execute(command("W1", START)).getResult();
                });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes.getLast().value()).isEqualTo("BLOCKED");
        assertThat(fixture.count("withdrawal_lock")).isZero();
    }

    /** 잠금을 커밋하기 전에 시작해 회원 행을 기다리게 한 호출의 결과 */
    private <T> Outcome<Object> callWhileLocking(Callable<T> call) {
        CountDownLatch isLocking = new CountDownLatch(1);
        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> transaction.execute(tx -> {
                    LockWithdrawalResult result = lockWithdrawal.execute(command("W1", START));
                    isLocking.countDown();
                    waitUntilSomeoneIsBlocked();
                    return result.getResult();
                }),
                () -> {
                    isLocking.await();
                    return call.call();
                });
        assertThat(outcomes.getFirst().error()).isNull();
        assertThat(outcomes.getFirst().value()).isEqualTo("LOCKED");
        return outcomes.getLast();
    }

    private static void assertRejectedByWithdrawal(Outcome<?> outcome) {
        assertThat(outcome.error())
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS));
    }

    private static PurchasePassCommand purchase() {
        return PurchasePassCommand.builder()
                .userId("U1")
                .requestKey("K1")
                .tenantId("001")
                .productId("PASS_30D")
                .confirmedChangeSeq(12)
                .build();
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }
}
