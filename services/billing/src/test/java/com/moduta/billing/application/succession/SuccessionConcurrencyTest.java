package com.moduta.billing.application.succession;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.succession.SuccessionTestData.describe;
import static com.moduta.billing.application.succession.SuccessionTestData.successions;
import static com.moduta.billing.application.succession.SuccessionTestData.unused;
import static com.moduta.billing.application.succession.SuccessionTestData.used;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.copy.ApplyTenantStatus;
import com.moduta.billing.application.pass.PurchasePass;
import com.moduta.billing.application.pass.dto.PurchasePassCommand;
import com.moduta.billing.application.succession.dto.RequestSuccessionCommand.RequestSuccessionCommandBuilder;
import com.moduta.billing.application.succession.dto.SuccessionResult;
import com.moduta.billing.application.withdrawal.CancelWithdrawal;
import com.moduta.billing.application.withdrawal.ConfirmWithdrawal;
import com.moduta.billing.application.withdrawal.LockWithdrawal;
import com.moduta.billing.application.withdrawal.dto.ConfirmWithdrawalCommand;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 두 pod에 함께 온 승계 요청, 구매, 탈퇴와 두 pod에서 함께 도는 승계 대기 발급. */
@BillingTest
class SuccessionConcurrencyTest {

    @Autowired
    RequestSuccession requestSuccession;

    @Autowired
    IssueWaitingSuccessions issueWaitingSuccessions;

    @Autowired
    PurchasePass purchasePass;

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    CancelWithdrawal cancelWithdrawal;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    MovableClock clock;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 1단계 청구 기록이 없던 회원의 같은 요청이 함께 와도 한 장만 발급하고 둘 다 처음 결과를 받는다")
    void storesSameRequestOnce() {
        List<Outcome<SuccessionResult>> outcomes = ConcurrentCalls.twice(() -> request(used("S1")));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes.getFirst().value())
                .usingRecursiveComparison()
                .isEqualTo(outcomes.getLast().value());
        assertThat(successions(fixture)).containsExactly("S1 STORED ISSUED>ISSUED");
        assertThat(fixture.count("pass")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 1단계·D-BIL-41 같은 회원의 같은 원본이 다른 번호로 함께 와도 한 장만 발급하고 나머지를 연결한다")
    void linksSameOriginOnce() {
        addMember();
        List<Outcome<SuccessionResult>> outcomes = ConcurrentCalls.together(
                () -> request(used("S1").sourcePassId("OLD")),
                () -> request(used("S2").sourcePassId("OLD")));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getSuccessionId())
                .doesNotContainNull()
                .satisfies(ids -> assertThat(ids.getFirst()).isEqualTo(ids.getLast()));
        assertThat(fixture.count("succession_request")).isOne();
        assertThat(fixture.count("succession_alias")).isOne();
        assertThat(fixture.count("pass")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 E3·D-BIL-41 같은 원본이 두 회원으로 함께 오면 먼저 저장된 회원에게만 발급하고 나머지는 보류한다")
    void holdsSameOriginOfOtherUser() {
        List<Outcome<SuccessionResult>> outcomes = ConcurrentCalls.together(
                () -> request(used("S1").sourcePassId("OLD")),
                () -> request(used("S2").sourcePassId("OLD").userId("U2")));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(successions(fixture))
                .isIn(
                        List.of("S1 STORED ISSUED>ISSUED", "S2 HELD OWNED_BY_OTHER"),
                        List.of("S1 HELD OWNED_BY_OTHER", "S2 STORED ISSUED>ISSUED"));
        assertThat(fixture.count("pass")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 E2·E3 탈퇴 취소 뒤의 재요청과 다른 회원의 같은 원본이 함께 와도 먼저 저장된 회원에게만 발급한다")
    void holdsRedecidedOriginOfOtherUser() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1").sourcePassId("OLD"));
        cancelWithdrawal.execute("U1", "W1");

        List<Outcome<SuccessionResult>> outcomes = ConcurrentCalls.together(
                () -> request(used("S1").sourcePassId("OLD")),
                () -> request(used("S2").sourcePassId("OLD").userId("U2")));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(successions(fixture))
                .isIn(
                        List.of("S1 STORED ISSUED>ISSUED", "S2 HELD OWNED_BY_OTHER"),
                        List.of("S1 HELD OWNED_BY_OTHER", "S2 STORED ISSUED>ISSUED"));
        assertThat(fixture.count("pass")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 E1 같은 번호가 두 회원으로 함께 오면 먼저 저장된 것만 남고 나머지는 내용이 달라 거절한다")
    void rejectsSameNumberOfOtherUser() {
        List<Outcome<SuccessionResult>> outcomes = ConcurrentCalls.together(
                () -> request(used("S1")), () -> request(used("S1").userId("U2")));

        assertThat(outcomes)
                .extracting(Outcome::error)
                .filteredOn(Objects::nonNull)
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_SUCCESSION_CONTENT_MISMATCH));
        assertThat(fixture.count("pass")).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-BIL-23 E1·D-BIL-48 같은 번호가 한 회원에게는 연결할 번호로, 다른 회원에게는 새 요청으로 함께 오면 먼저 온 것만 남기고 나머지는 거절한다")
    void rejectsLinkedNumberOfOtherUser(boolean isLinkFirst) {
        request(used("S1"));
        Supplier<SuccessionResult> link = () -> request(used("S2").sourcePassId("OLD-S1"));
        Supplier<SuccessionResult> issue = () -> request(used("S2").userId("U2"));
        CountDownLatch isStored = new CountDownLatch(1);

        List<Outcome<SuccessionResult>> outcomes = ConcurrentCalls.together(
                () -> transaction.execute(tx -> {
                    SuccessionResult result = (isLinkFirst ? link : issue).get();
                    isStored.countDown();
                    waitUntilSomeoneIsBlocked();
                    return result;
                }),
                () -> {
                    isStored.await();
                    return (isLinkFirst ? issue : link).get();
                });

        assertThat(outcomes.getFirst().error()).isNull();
        assertThat(outcomes.getLast().error())
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_SUCCESSION_CONTENT_MISMATCH));
        assertThat(successions(fixture))
                .isEqualTo(
                        isLinkFirst
                                ? List.of("S1 STORED ISSUED>ISSUED")
                                : List.of("S1 STORED ISSUED>ISSUED", "S2 STORED ISSUED>ISSUED"));
        assertThat(fixture.count("succession_alias")).isEqualTo(isLinkFirst ? 1 : 0);
        assertThat(fixture.count("pass")).isEqualTo(isLinkFirst ? 1 : 2);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 3단계·D-BIL-01 승계와 구매가 함께 오면 먼저 한 쪽만 이용권을 갖고, 늦은 승계는 기다리고 늦은 구매는 거절된다")
    void issuesOneWithPurchase() {
        addMember();
        sellFreePass();

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(() -> request(used("S1")), this::purchase);

        assertThat(outcomes.getFirst().error()).isNull();
        assertThat(fixture.count("pass WHERE status = 'ISSUED'")).isOne();
        assertThat(successions(fixture))
                .containsExactly(
                        isPurchased(outcomes.getLast()) ? "S1 STORED WAITING>WAITING" : "S1 STORED ISSUED>ISSUED");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 E2 승계와 탈퇴 잠금이 함께 오면 먼저 저장했을 때만 발급하고 그 이용권은 남은 이용권으로 센다")
    void ordersWithWithdrawalLock() {
        addMember();
        List<Outcome<Object>> outcomes = ConcurrentCalls.together(() -> request(used("S1")), this::lock);

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        int remaining = Integer.parseInt(fixture.texts("SELECT remaining_pass_count FROM withdrawal_lock")
                .getFirst());
        assertThat(successions(fixture))
                .containsExactly(remaining == 1 ? "S1 STORED ISSUED>ISSUED" : "S1 WITHDRAWING W1");
        assertThat(fixture.count("pass")).isEqualTo(remaining);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 E2 탈퇴 처리 중이던 요청의 재요청과 취소가 함께 오면 취소가 먼저일 때만 발급한다")
    void ordersWithCancellation() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1"));

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(() -> request(used("S1")), () -> {
            cancelWithdrawal.execute("U1", "W1");
            return true;
        });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        String answer = describe(
                (SuccessionResult) Objects.requireNonNull(outcomes.getFirst().value()));
        assertThat(answer).isIn("S1 STORED ISSUED 저장 번호", "S1 WITHDRAWING W1");
        assertThat(fixture.count("pass")).isEqualTo(answer.contains("STORED") ? 1 : 0);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 E2 탈퇴 확정과 새 요청, 재요청이 함께 와도 모두 최종 거절로 끝나고 발급하지 않는다")
    void rejectsWithConfirmation() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1"));

        together(
                () -> {
                    request(used("S1"));
                    return request(used("S2"));
                },
                this::confirm);

        assertThat(successions(fixture))
                .containsExactly("S1 REJECTED WITHDRAWAL_CONFIRMED", "S2 REJECTED WITHDRAWAL_CONFIRMED");
        assertThat(fixture.count("pass")).isZero();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 P1 두 pod에서 승계 대기 발급이 함께 돌아도 한 장만 발급하고 한 번만 알린다")
    void issuesWaitingOnce() {
        addFreedWaiting();

        together(this::issueWaiting, this::issueWaiting);

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>ISSUED");
        assertThat(fixture.count("pass WHERE issue_type = 'SUCCESSION'")).isOne();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 E4 승계 대기 발급과 구매가 함께 오면 구매가 먼저일 때 승계 대기를 두고 알리지 않는다")
    void keepsWaitingBehindPurchase() {
        sellFreePass();
        addFreedWaiting();

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(this::issueWaiting, this::purchase);

        assertThat(outcomes.getFirst().error()).isNull();
        boolean isPurchased = isPurchased(outcomes.getLast());
        assertThat(successions(fixture))
                .containsExactly(isPurchased ? "S1 STORED WAITING>WAITING" : "S1 STORED WAITING>ISSUED");
        assertThat(fixture.count("pass WHERE status = 'ISSUED' AND (expires_at IS NULL OR expires_at > '%s')"
                        .formatted(START.plusHours(1))))
                .isOne();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(isPurchased ? 0 : 1);
    }

    @Test
    @DisplayName("F-BIL-23 E4·D-BIL-65 발급할 회원을 찾은 뒤 탈퇴가 먼저 잠기면 승계 대기를 두고, 이어서 확정되면 소멸한다")
    void keepsWaitingBehindWithdrawal() throws Exception {
        addFreedWaiting();
        CountDownLatch isLocking = new CountDownLatch(1);

        together(
                () -> transaction.execute(tx -> {
                    lock();
                    isLocking.countDown();
                    waitUntilSomeoneIsBlocked();
                    return true;
                }),
                () -> {
                    isLocking.await();
                    return issueWaiting();
                });

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>WAITING");
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
        confirm();
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>VOID");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-23 P1·D-BIL-65 승계 대기 발급과 새 승계 요청이 함께 와도 먼저 받은 것을 발급하고 새 요청은 기다린다")
    void issuesEarlierFirst() {
        addFreedWaiting();

        together(() -> request(unused("S2")), this::issueWaiting);

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>ISSUED", "S2 STORED WAITING>WAITING");
    }

    @Test
    @DisplayName("F-BIL-23 3단계 발급을 커밋하기 전에 온 운영 종료는 기다렸다가 적용돼 보유자 알림에서 이 이용권이 빠지지 않는다")
    void holdsTenantStatusUntilIssued() {
        fixture.addTenant("001", "ACTIVE");
        CountDownLatch isIssued = new CountDownLatch(1);

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> transaction.execute(tx -> {
                    request(used("S1"));
                    isIssued.countDown();
                    waitUntilSomeoneIsBlocked();
                    return fixture.texts("SELECT current_status FROM tenant_snapshot")
                            .getFirst();
                }),
                () -> {
                    isIssued.await();
                    end();
                    return fixture.count("pass");
                });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes).extracting(Outcome::value).containsExactly("ACTIVE", 1);
    }

    @Test
    @DisplayName("F-BIL-23 P1·D-BIL-65 운영 종료를 적용하는 동안 승계 대기를 발급하면 기다렸다가 종료된 지자체로 보고 알리지 않는다")
    void readsEndedStatusWhileIssuing() {
        fixture.addTenant("001", "ACTIVE");
        addFreedWaiting();
        CountDownLatch isEnding = new CountDownLatch(1);

        together(
                () -> transaction.execute(tx -> {
                    end();
                    isEnding.countDown();
                    waitUntilSomeoneIsBlocked();
                    return true;
                }),
                () -> {
                    isEnding.await();
                    return issueWaiting();
                });

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>ISSUED");
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    /** 회원 행이 이미 있어야 회원 행을 잡는 것만으로 차례를 세우는지 볼 수 있다. 없으면 회원 행을 넣을 때도 서로 기다린다. */
    private void addMember() {
        jdbc.sql("INSERT INTO member (user_id) VALUES ('U1')").update();
    }

    private SuccessionResult request(RequestSuccessionCommandBuilder command) {
        return requestSuccession.execute(command.build());
    }

    private Object issueWaiting() {
        issueWaitingSuccessions.execute();
        return true;
    }

    /** 막던 이용권이 한 시간 뒤에 끝나 발급할 수 있게 된 승계 대기 S1 */
    private void addFreedWaiting() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START.plusHours(1), START.minusDays(1));
        request(used("S1"));
        clock.moveTo(START.plusHours(1).toZonedDateTime());
    }

    private void sellFreePass() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPolicy("001", 12, 0, true);
    }

    private Object purchase() {
        return purchasePass.execute(PurchasePassCommand.builder()
                .userId("U1")
                .requestKey("K1")
                .tenantId("001")
                .productId("PASS_30D")
                .confirmedChangeSeq(12)
                .build());
    }

    /** 구매가 늦었으면 승계 이용권을 이미 가진 것으로 거절돼야 한다. 다른 오류는 정상 거절로 보지 않는다. */
    private static boolean isPurchased(Outcome<Object> purchase) {
        if (purchase.error() == null) {
            return true;
        }
        assertThat(purchase.error())
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_PASS_ALREADY_OWNED));
        return false;
    }

    private Object lock() {
        return lockWithdrawal.execute(LockWithdrawalCommand.builder()
                .userId("U1")
                .withdrawalRequestId("W1")
                .acceptedAt(START)
                .build());
    }

    private Object confirm() {
        confirmWithdrawal.execute(ConfirmWithdrawalCommand.builder()
                .userId("U1")
                .withdrawalRequestId("W1")
                .confirmedAt(START.plusHours(1))
                .occurredAt(START.plusHours(1))
                .build());
        return true;
    }

    private void end() {
        applyTenantStatus.execute(TenantStatusUpdate.fromEvent(
                "001", "APPLY", 5L, TenantStatusUpdate.applied(5L, "ENDED", START, false), null));
    }

    private static void together(Callable<Object> first, Callable<Object> second) {
        assertThat(ConcurrentCalls.together(first, second))
                .extracting(Outcome::error)
                .containsOnlyNulls();
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }
}
