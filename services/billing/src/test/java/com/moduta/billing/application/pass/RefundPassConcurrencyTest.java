package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.pass.PassRefundResults.completed;
import static com.moduta.billing.application.pass.PassRefundResults.failed;
import static com.moduta.billing.application.pass.RefundPassTest.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.ConfirmPassUsageCommand;
import com.moduta.billing.application.pass.dto.RefundPassResult;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.application.withdrawal.LockWithdrawal;
import com.moduta.billing.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 환불 접수와 결과가 두 pod에서 다른 처리와 겹칠 때. 사용 표시와 겹치는 것은 {@link MarkPassUsageConcurrencyTest}에서 본다. */
@BillingTest
class RefundPassConcurrencyTest {

    @Autowired
    RefundPass refundPass;

    @Autowired
    ApplyPassRefundResult applyPassRefundResult;

    @Autowired
    CheckPassRefunds checkPassRefunds;

    @Autowired
    ConfirmPassUsage confirmPassUsage;

    @Autowired
    LockWithdrawal lockWithdrawal;

    @Autowired
    PaymentPort payments;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void buyPass() {
        fixture.addPaidPass("P1", "U1", "001", null);
        when(payments.requestRefund(any(), any(), any(), anyInt())).thenReturn(Optional.empty());
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-04 A1 같은 환불 요청이 함께 와도 한 번만 접수해 payment에 한 번 요청하고, 둘 다 같은 시도를 받는다")
    void acceptsOnce() {
        List<Outcome<RefundPassResult>> outcomes = ConcurrentCalls.twice(() -> refundPass.execute(command("K1", "P1")));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        List<RefundPassResult> results = outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .toList();
        assertThat(results).extracting(RefundPassResult::isCreated).containsExactlyInAnyOrder(true, false);
        assertThat(results)
                .extracting(RefundPassResult::getRefundAttemptId)
                .containsOnly(results.getFirst().getRefundAttemptId());
        verify(payments, times(1)).requestRefund(any(), any(), any(), anyInt());
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-04 E1 고유값이 다른 환불 요청이 함께 오면 하나만 접수하고 다른 쪽은 환불할 수 없다고 거절한다")
    void acceptsOneOfTwo() {
        List<Outcome<RefundPassResult>> outcomes = ConcurrentCalls.together(
                () -> refundPass.execute(command("K1", "P1")), () -> refundPass.execute(command("K2", "P1")));

        assertThat(outcomes).filteredOn(outcome -> outcome.error() == null).hasSize(1);
        assertRefused(outcomes, BillingErrorCode.BIL_PASS_NOT_REFUNDABLE);
        assertThat(fixture.count("pass_refund")).isOne();
        verify(payments, times(1)).requestRefund(any(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("F-BIL-04 2단계·D-BIL-09 신청 기한 안에 받은 요청은 회원 행을 기다리는 사이에 기한이 지나도 전액으로 접수한다")
    void acceptsWithinWindowAfterWaiting() {
        OffsetDateTime requestedAt = START.plusDays(6).minusSeconds(1);
        clock.advance(Duration.between(START, requestedAt));

        RefundPassResult result = refundWhileMemberIsLocked(Duration.ofSeconds(1));

        assertThat(result.getRefundRule()).isEqualTo("FULL");
        assertThat(result.getAmount()).isEqualTo(30_000);
        assertThat(result.getRequestedAt()).isEqualTo(requestedAt);
    }

    @Test
    @DisplayName("F-BIL-04 2단계·R-BIL-04 비례 환불의 남은 일수는 회원 행을 기다린 시간만큼 줄지 않는다")
    void keepsRemainingDaysAfterWaiting() {
        jdbc.sql("UPDATE pass SET valid_use_count = 1, started_at = :startedAt, expires_at = :expiresAt")
                .param("startedAt", START.minusDays(20))
                .param("expiresAt", START.plusDays(10))
                .update();

        RefundPassResult result = refundWhileMemberIsLocked(Duration.ofSeconds(1));

        assertThat(result.getRefundRule()).isEqualTo("PRORATED");
        assertThat(result.getAmount()).isEqualTo(10_000);
        assertThat(result.getRequestedAt()).isEqualTo(START);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-04 E1·F-BIL-13 탈퇴 잠금과 겹치면 환불이 확인 중이라 잠그지 않거나, 잠갔으면 환불을 받지 않는다")
    void doesNotOverlapWithdrawal() {
        List<Outcome<String>> outcomes = ConcurrentCalls.together(
                () -> refundPass.execute(command("K1", "P1")).getStatus(),
                () -> lockWithdrawal
                        .execute(LockWithdrawalCommand.builder()
                                .userId("U1")
                                .withdrawalRequestId("W1")
                                .acceptedAt(START)
                                .build())
                        .getResult());

        assertThat(outcomes.getLast().error()).isNull();
        if (outcomes.getFirst().error() == null) {
            assertThat(outcomes.getLast().value()).isEqualTo("BLOCKED");
            assertThat(fixture.count("withdrawal_lock")).isZero();
        } else {
            assertRefused(outcomes, BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS);
            assertThat(outcomes.getLast().value()).isEqualTo("LOCKED");
            assertThat(fixture.count("pass_refund")).isZero();
        }
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-19·D-BIL-45 같은 완료가 요청의 응답과 이벤트로 함께 와도 둘 다 정상으로 끝나고 한 번만 반영한다")
    void completesOnce() {
        fixture.addCheckingRefund("RF1", "P1", 0, START.plusMinutes(1));

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.twice(() -> {
            applyPassRefundResult.execute(completed("RF1", "P1", 30_000));
            return true;
        });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "REFUNDED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
        assertThat(fixture.count("ops_case")).isZero();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 2단계 두 pod의 확인이 겹쳐도 한 회차에 한 번만 payment에 다시 요청한다")
    void checksOnce() {
        fixture.addCheckingRefund("RF1", "P1", 0, START);

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.twice(() -> {
            checkPassRefunds.execute();
            return true;
        });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        verify(payments, times(1)).requestRefund(any(), any(), any(), anyInt());
        assertThat(fixture.row("SELECT * FROM pass_refund")).containsEntry("check_count", 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-19·F-BIL-16 E2 환불 결과와 늦은 대여 확정이 함께 와도 순서와 관계없이 끝 상태가 같다")
    void settlesRideWithResult() {
        fixture.addCheckingRefund("RF1", "P1", 0, START.plusMinutes(1));
        fixture.addPaidPass("P2", "U1", "001", null);
        fixture.addCheckingRefund("RF2", "P2", 0, START.plusMinutes(1));

        assertThat(ConcurrentCalls.together(() -> confirmRide("P1"), () -> {
                    applyPassRefundResult.execute(failed("RF1", "P1"));
                    return true;
                }))
                .extracting(Outcome::error)
                .containsOnlyNulls();
        assertThat(ConcurrentCalls.together(() -> confirmRide("P2"), () -> {
                    applyPassRefundResult.execute(completed("RF2", "P2", 30_000));
                    return true;
                }))
                .extracting(Outcome::error)
                .containsOnlyNulls();

        assertThat(fixture.texts(
                        "SELECT pass_id || '=' || status || '/' || is_confirm_held FROM pass_usage ORDER BY 1"))
                .containsExactly("P1=USED/false", "P2=RELEASED/false");
        assertThat(fixture.texts("SELECT pass_id || '=' || status || '/' || valid_use_count FROM pass ORDER BY 1"))
                .containsExactly("P1=ISSUED/1", "P2=REFUNDED/0");
        assertThat(fixture.texts("SELECT case_type || '=' || target_id FROM ops_case"))
                .containsExactly("REFUNDED_PASS_RIDE=001-P2");
    }

    /** 환불 요청이 회원 행을 기다리는 동안 시계를 옮긴 뒤 놓아준다. */
    private RefundPassResult refundWhileMemberIsLocked(Duration wait) {
        CountDownLatch isMemberLocked = new CountDownLatch(1);
        List<Outcome<RefundPassResult>> outcomes = ConcurrentCalls.together(
                () -> {
                    isMemberLocked.await();
                    return refundPass.execute(command("K1", "P1"));
                },
                () -> transaction.execute(tx -> {
                    jdbc.sql("SELECT user_id FROM member WHERE user_id = 'U1' FOR UPDATE")
                            .query(String.class)
                            .single();
                    isMemberLocked.countDown();
                    waitUntilSomeoneIsBlocked();
                    clock.advance(wait);
                    return null;
                }));
        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        return Objects.requireNonNull(outcomes.getFirst().value());
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }

    /** 이용권마다 대여 하나. 대여와 요청 번호는 {@code 001-이용권 번호}다. */
    private boolean confirmRide(String passId) {
        confirmPassUsage.execute(ConfirmPassUsageCommand.builder()
                .tenantId("001")
                .rentalId("001-" + passId)
                .rentRequestId("001-" + passId)
                .userId("U1")
                .passId(passId)
                .startedAt(START)
                .build());
        return true;
    }

    private static <T> void assertRefused(List<Outcome<T>> outcomes, BillingErrorCode expected) {
        assertThat(outcomes)
                .extracting(Outcome::error)
                .filteredOn(Objects::nonNull)
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
