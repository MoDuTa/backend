package com.moduta.billing.application.notice;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.copy.ApplyTenantName;
import com.moduta.billing.application.copy.ApplyTenantStatus;
import com.moduta.billing.application.pass.ApplyPaymentResult;
import com.moduta.billing.application.pass.PurchasePass;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.pass.dto.PurchasePassCommand;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.copy.TenantName;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.event.testing.OutboxEvents.Saved;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 두 pod의 알림 작업, 이용권 발급, 지자체 상태 적용이 겹칠 때. */
@BillingTest
class RequestClosureNoticesConcurrencyTest {

    @Autowired
    RequestClosureNotices requestClosureNotices;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    ApplyPaymentResult applyPaymentResult;

    @Autowired
    PurchasePass purchasePass;

    @Autowired
    ApplyTenantName applyTenantName;

    @Autowired
    MovableClock clock;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @RepeatedTest(5)
    @DisplayName("F-BIL-22 3단계 두 pod가 같은 작업을 함께 처리해도 회원마다 한 번만 요청하고 작업을 끝낸다")
    void alertsOnceByTwoPods() {
        fixture.addTenant("001", "ACTIVE");
        RequestClosureNoticesTest.addHolders(jdbc, "001", 1_500);
        apply(4, "PAUSED");

        assertSucceeded(ConcurrentCalls.twice(run(requestClosureNotices::execute)));
        // 한쪽이 자리를 내주고 물러났으면 남은 묶음은 다음 회차의 몫이다
        requestClosureNotices.execute();

        assertThat(fixture.texts("SELECT count(*) || ' ' || count(DISTINCT message_key) FROM outbox_event"))
                .containsExactly("1500 1500");
        assertThat(fixture.texts("SELECT job_status FROM closure_notice_job")).containsExactly("DONE");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-22 2단계·D-BIL-20 알림 작업과 중지 뒤 발급이 같은 회원을 함께 처리해도 서로 막지 않고 한 번만 알린다")
    void alertsOnceWithIssue() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPass("P1", "U1", "001");
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
        apply(4, "PAUSED");

        assertSucceeded(ConcurrentCalls.together(
                run(requestClosureNotices::execute), run(() -> applyPaymentResult.execute(succeeded()))));

        assertThat(fixture.texts("SELECT job_status FROM closure_notice_job")).containsExactly("DONE");
        assertThat(fixture.count("pass")).isEqualTo(2);
        assertThat(OutboxEvents.all(jdbc)).extracting(Saved::messageKey).containsExactly("U1");
    }

    @Test
    @DisplayName("F-BIL-22 2단계 발급이 먼저 알린 회원을 커밋하기 전이면 기다렸다가 빼고 나머지만 알린다")
    void waitsForIssueInProgress() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U2", "001");
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
        apply(4, "PAUSED");
        CountDownLatch isIssued = new CountDownLatch(1);

        assertSucceeded(
                ConcurrentCalls.together(inTransaction(() -> applyPaymentResult.execute(succeeded()), isIssued), () -> {
                    isIssued.await();
                    requestClosureNotices.execute();
                    return true;
                }));

        assertThat(fixture.texts("SELECT user_id || ' ' || requested_by FROM closure_notice_sent ORDER BY 1"))
                .containsExactly("U1 ISSUE", "U2 JOB");
        assertThat(OutboxEvents.all(jdbc)).extracting(Saved::messageKey).containsExactlyInAnyOrder("U1", "U2");
        assertThat(fixture.texts("SELECT job_status FROM closure_notice_job")).containsExactly("DONE");
    }

    @Test
    @DisplayName("F-BIL-02 A2·F-BIL-22 무료 이용권을 발급하는 동안 온 운영 중지는 발급을 기다리고, 그 회원에게도 한 번 알린다")
    void alertsFreePassIssuedFirst() {
        sellFreePass();
        CountDownLatch isIssued = new CountDownLatch(1);

        assertSucceeded(ConcurrentCalls.together(inTransaction(() -> purchasePass.execute(free()), isIssued), () -> {
            isIssued.await();
            apply(4, "PAUSED");
            requestClosureNotices.execute();
            return true;
        }));

        assertThat(fixture.count("pass")).isOne();
        assertThat(OutboxEvents.all(jdbc)).extracting(Saved::messageKey).containsExactly("U1");
    }

    @Test
    @DisplayName("F-BIL-02 A2·E4 운영 중지를 적용하는 동안 온 무료 구매는 적용을 기다렸다가 거절하고 발급하지 않는다")
    void rejectsFreePassAfterPause() {
        sellFreePass();
        CountDownLatch isPaused = new CountDownLatch(1);

        List<Outcome<Boolean>> outcomes =
                ConcurrentCalls.together(inTransaction(() -> apply(4, "PAUSED"), isPaused), () -> {
                    isPaused.await();
                    purchasePass.execute(free());
                    return true;
                });

        assertFreePassRejected(outcomes);
    }

    @Test
    @DisplayName("F-BIL-02 2단계·A2·E4 무료 구매가 지자체 사본을 기다리는 사이 중지 예정의 적용 시각이 되면 거절하고 발급하지 않는다")
    void rejectsFreePassWhenReservationComesDueWhileWaiting() {
        sellFreePass();
        fixture.schedule("001", "PAUSED", START.plusMinutes(1));
        CountDownLatch isRenaming = new CountDownLatch(1);

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                inTransaction(
                        () -> applyTenantName.execute(new TenantName("001", "새가람시", 9)),
                        isRenaming,
                        () -> clock.advance(Duration.ofMinutes(1))),
                () -> {
                    isRenaming.await();
                    purchasePass.execute(free());
                    return true;
                });

        assertFreePassRejected(outcomes);
    }

    @Test
    @DisplayName("F-BIL-22 E2·D-BIL-69 다시 활성이 적용되는 동안 시작한 묶음은 적용을 기다렸다가 보내지 않고 작업을 끝낸다")
    void stopsWhenResumedTogether() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPass("P1", "U1", "001");
        apply(4, "PAUSED");
        CountDownLatch isResumed = new CountDownLatch(1);

        assertSucceeded(ConcurrentCalls.together(inTransaction(() -> apply(5, "ACTIVE"), isResumed), () -> {
            isResumed.await();
            requestClosureNotices.execute();
            return true;
        }));

        assertThat(OutboxEvents.all(jdbc)).isEmpty();
        assertThat(fixture.texts("SELECT job_status FROM closure_notice_job")).containsExactly("STOPPED");
    }

    private void assertFreePassRejected(List<Outcome<Boolean>> outcomes) {
        assertThat(outcomes.getFirst().error()).isNull();
        assertThat(outcomes.getLast().error())
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.getErrorCode())
                                .isEqualTo(BillingErrorCode.BIL_TENANT_NOT_PURCHASABLE));
        assertThat(fixture.count("pass")).isZero();
        assertThat(fixture.count("purchase_order")).isZero();
    }

    private void sellFreePass() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPolicy("001", 12, 0, true);
    }

    private static PurchasePassCommand free() {
        return PurchasePassCommand.builder()
                .userId("U1")
                .requestKey("K1")
                .tenantId("001")
                .productId("PASS_30D")
                .confirmedChangeSeq(12)
                .build();
    }

    private static ApplyPaymentResultCommand succeeded() {
        return ApplyPaymentResultCommand.of(
                "PAY-1",
                "O1",
                "U1",
                "001",
                "SUCCEEDED",
                START,
                List.of(new ApplyPaymentResultCommand.Item("ITEM-1", "PASS", "O1", 30_000)));
    }

    private void apply(long appliedNo, String status) {
        applyTenantStatus.execute(TenantStatusUpdate.fromEvent(
                "001",
                "APPLY",
                appliedNo,
                TenantStatusUpdate.applied(appliedNo, status, START, status.equals("ACTIVE")),
                null));
    }

    /** 한 일을 커밋하지 않고 알린 뒤, 다른 연결이 이 트랜잭션의 잠금을 기다릴 때 커밋한다. */
    private Callable<Boolean> inTransaction(Runnable work, CountDownLatch isDone) {
        return inTransaction(work, isDone, () -> {});
    }

    /** @param whileWaiting 다른 연결이 기다리기 시작한 뒤, 커밋하기 전에 할 일 */
    private Callable<Boolean> inTransaction(Runnable work, CountDownLatch isDone, Runnable whileWaiting) {
        return () -> transaction.execute(tx -> {
            work.run();
            isDone.countDown();
            await().pollInSameThread()
                    .atMost(Duration.ofSeconds(5))
                    .until(() ->
                            fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
            whileWaiting.run();
            return true;
        });
    }

    private static Callable<Boolean> run(Runnable work) {
        return () -> {
            work.run();
            return true;
        };
    }

    private static void assertSucceeded(List<Outcome<Boolean>> outcomes) {
        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
    }
}
