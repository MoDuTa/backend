package com.moduta.billing.application.opscase;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.opscase.RestartDiffRefundTest.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.ApplyDiffRefundResult;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.port.AccountPort;
import com.moduta.billing.application.port.AccountPort.OperatorPage;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.charge.DiffRefund;
import com.moduta.billing.domain.charge.DiffRefundRepository;
import com.moduta.billing.domain.opscase.OperatorState;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 두 pod에 함께 온 배정, 처리, 담당 계정 중지, 환불 결과. C1은 담당 계정 OP1의 버전 3이 맡은 차액 환불 실패 건이다. */
@BillingTest
class OpsCaseConcurrencyTest {

    private static final String ATTEMPTS =
            "SELECT refund_reason_id || ' ' || status FROM diff_refund ORDER BY attempt_seq";
    private static final String ASSIGNEES = "SELECT coalesce(assignee_id, '-') FROM ops_case WHERE case_id = 'C1'";

    @Autowired
    AssignCase assignCase;

    @Autowired
    ListMyCases listMyCases;

    @Autowired
    CloseMyCase closeMyCase;

    @Autowired
    RestartDiffRefund restartDiffRefund;

    @Autowired
    ApplyOperatorState applyOperatorState;

    @Autowired
    ReconcileOperatorCopies reconcileOperatorCopies;

    @Autowired
    ApplyDiffRefundResult applyDiffRefundResult;

    @Autowired
    DiffRefundCaseRecorder diffRefundCases;

    @Autowired
    DiffRefundRepository diffRefunds;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    AccountPort accountPort;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addCase() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addDiffRefund("A1", "FAILED", 0, null);
        fixture.addOperator("OP1", "ACTIVE", 3);
        fixture.addOperator("OP2", "ACTIVE", 1);
        fixture.addCase("C1", "DIFF_REFUND_FAILED", "DIFF_REFUND", "A1:2:1");
        fixture.assignCase("C1", "OP1", 3);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 수동 확인 배정: 계정 중지와 배정이 겹쳐도 중지된 계정에 배정이 남지 않는다")
    void assignsWhileStopping() {
        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> assignCase.execute(AssignCaseTest.command("C1", "OP2", 1)), stop("OP2", 2));

        assertThat(errors(outcomes)).isSubsetOf(BillingErrorCode.BIL_OPERATOR_NOT_ACTIVE);
        assertThat(fixture.texts(ASSIGNEES)).containsExactly(errors(outcomes).isEmpty() ? "-" : "OP1");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .hasSize(errors(outcomes).isEmpty() ? 2 : 0);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 수동 확인 배정·하루 한 번 대조: 대조로 계정이 중지되는 것과 배정이 겹쳐도 배정이 남지 않는다")
    void assignsWhileReconciling() {
        when(accountPort.listBillingOperators(null)).thenReturn(new OperatorPage(List.of(), null));

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> assignCase.execute(AssignCaseTest.command("C1", "OP2", 1)), this::reconcile);

        // 대조가 이전 담당자 OP1을 먼저 중지했으면 순서가 올라 배정이 충돌한다
        assertThat(errors(outcomes))
                .isSubsetOf(BillingErrorCode.BIL_OPERATOR_NOT_ACTIVE, BillingErrorCode.BIL_ASSIGN_SEQ_CONFLICT);
        assertThat(fixture.texts(ASSIGNEES)).containsExactly("-");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 수동 확인 배정·D-BIL-68 재배정과 또 실패가 겹치면 지금 담당자에게 알리거나 재배정이 충돌한다")
    void reassignsWhileFailingAgain() {
        restart();

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> assignCase.execute(AssignCaseTest.command("C1", "OP2", 1)), this::failAgain);

        boolean isReassigned = errors(outcomes).isEmpty();
        assertThat(errors(outcomes)).isSubsetOf(BillingErrorCode.BIL_ASSIGN_SEQ_CONFLICT);
        assertThat(fixture.texts("SELECT assignee_id || ' ' || assign_seq FROM ops_case"))
                .containsExactly(isReassigned ? "OP2 3" : "OP1 2");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .extracting(event -> event.payload().get("assigneeId").asString())
                .containsExactlyElementsOf(isReassigned ? List.of("OP2", "OP2") : List.of("OP1"));
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 수동 확인 배정: 두 MASTER가 같은 순서로 다른 담당자를 정하면 한 명만 배정하고 한 번만 알린다")
    void assignsOnce() {
        fixture.addOperator("OP3", "ACTIVE", 1);

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> assignCase.execute(AssignCaseTest.command("C1", "OP2", 1)),
                () -> assignCase.execute(AssignCaseTest.command("C1", "OP3", 1)));

        assertThat(errors(outcomes)).containsExactly(BillingErrorCode.BIL_ASSIGN_SEQ_CONFLICT);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 3단계 두 번 함께 다시 시작해도 새 시도와 이력은 하나다")
    void restartsOnce() {
        List<Outcome<Object>> outcomes = ConcurrentCalls.twice(this::restart);

        assertThat(errors(outcomes)).isEmpty();
        assertThat(fixture.texts(ATTEMPTS)).containsExactly("A1:2:1 FAILED", "A1:2:2 WAITING");
        assertThat(fixture.texts("SELECT action FROM ops_case_history ORDER BY history_id"))
                .containsExactly("CHECKED", "RESTARTED");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 3단계·E3 재시작과 계정 중지가 겹치면 하나씩 끝나고, 배정은 풀린다")
    void restartsWhileStopping() {
        List<Outcome<Object>> outcomes = ConcurrentCalls.together(this::restart, stop("OP1", 4));

        assertThat(errors(outcomes)).isSubsetOf(BillingErrorCode.BIL_OPERATOR_NOT_ALLOWED);
        assertThat(fixture.count("diff_refund")).isEqualTo(errors(outcomes).isEmpty() ? 2 : 1);
        assertThat(fixture.texts(ASSIGNEES)).containsExactly("-");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 3단계 실패했던 시도의 늦은 완료와 재시작이 겹치면 하나씩 끝나고, 이미 완료된 차액은 다시 시작하지 않는다")
    void restartsWhileCompleting() {
        List<Outcome<Object>> outcomes = ConcurrentCalls.together(this::restart, () -> {
            applyDiffRefundResult.execute(result("A1:2:1", new Completed("REF-1", 100, 100, 0, START)));
            return "완료";
        });

        assertThat(errors(outcomes)).isSubsetOf(BillingErrorCode.BIL_CASE_CLOSED);
        if (errors(outcomes).isEmpty()) {
            assertThat(fixture.texts(ATTEMPTS)).containsExactly("A1:2:1 FAILED", "A1:2:2 WAITING");
            assertThat(fixture.texts("SELECT case_type FROM ops_case ORDER BY 1"))
                    .containsExactly("DIFF_REFUND_FAILED", "RESULT_MISMATCH");
        } else {
            assertThat(fixture.texts(ATTEMPTS)).containsExactly("A1:2:1 COMPLETED");
        }
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-19 3단계·D-BIL-68 다시 시작한 시도의 실패와 계정 중지가 겹쳐도 건은 하나이고 배정 대기로 남는다")
    void failsAgainWhileStopping() {
        restart();

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(this::failAgain, stop("OP1", 4));

        assertThat(errors(outcomes)).isEmpty();
        assertThat(fixture.texts(ATTEMPTS)).containsExactly("A1:2:1 FAILED", "A1:2:2 FAILED");
        assertThat(fixture.count("ops_case")).isOne();
        assertThat(fixture.texts(ASSIGNEES)).containsExactly("-");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 E2 두 pod가 같은 시도를 함께 알리려 해도 담당자에게 한 번만 알린다")
    void alertsUnconfirmedOnce() {
        restart();
        DiffRefund restarted = diffRefunds.findById("A1:2:2").orElseThrow();

        List<Outcome<Object>> outcomes = ConcurrentCalls.twice(() -> alertUnconfirmed(restarted));

        assertThat(errors(outcomes)).isEmpty();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 E2 담당자에게 알리는 사이에 완료가 와도 서로 기다리다 멈추지 않고 완료로 끝난다")
    void alertsWhileCompleting() {
        restart();
        DiffRefund restarted = diffRefunds.findById("A1:2:2").orElseThrow();

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(() -> alertUnconfirmed(restarted), () -> {
            applyDiffRefundResult.execute(result("A1:2:2", new Completed("REF-2", 100, 100, 0, START)));
            return "완료";
        });

        assertThat(errors(outcomes)).isEmpty();
        assertThat(fixture.texts(ATTEMPTS)).containsExactly("A1:2:1 FAILED", "A1:2:2 COMPLETED");
        assertThat(fixture.texts("SELECT status FROM ops_case")).containsExactly("CLOSED");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 수동 확인 종료: 두 번 함께 닫아도 이력은 한 번 남고 같은 결과를 준다")
    void closesOnce() {
        fixture.addCase("C2", "LATE_SUCCESS", "ORDER", "O1");
        fixture.assignCase("C2", "OP1", 3);

        List<Outcome<Object>> outcomes =
                ConcurrentCalls.twice(() -> closeMyCase.execute(OperatorAccessTest.close("C2", "OP1", 3L)));

        assertThat(errors(outcomes)).isEmpty();
        assertThat(outcomes.getFirst().value()).isEqualTo(outcomes.getLast().value());
        assertThat(fixture.texts("SELECT action FROM ops_case_history ORDER BY history_id"))
                .containsExactly("CHECKED", "CLOSED");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 수동 확인 종료·E3 종료와 계정 중지가 겹치면 닫은 건은 그대로 두고, 닫지 못한 건은 배정 대기로 돌린다")
    void closesWhileStopping() {
        jdbc.sql("UPDATE ops_case SET case_type = 'RESULT_MISMATCH'").update();

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> closeMyCase.execute(OperatorAccessTest.close("C1", "OP1", 3L)), stop("OP1", 4));

        assertThat(errors(outcomes)).isSubsetOf(BillingErrorCode.BIL_OPERATOR_NOT_ALLOWED);
        assertThat(fixture.texts("SELECT status || ' ' || coalesce(assignee_id, '-') FROM ops_case"))
                .containsExactly(errors(outcomes).isEmpty() ? "CLOSED OP1" : "OPEN -");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-21 하루 한 번 대조: 두 pod가 함께 대조하고 통지도 겹쳐도 배정을 한 번만 푼다")
    void releasesOnce() {
        when(accountPort.listBillingOperators(null)).thenReturn(new OperatorPage(List.of(), null));

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> {
                    reconcileOperatorCopies.execute();
                    return "대조";
                },
                () -> {
                    reconcileOperatorCopies.execute();
                    return stop("OP1", 4).call();
                });

        assertThat(errors(outcomes)).isEmpty();
        assertThat(fixture.texts(ApplyOperatorStateTest.OPERATORS)).containsExactly("OP1 STOPPED 4", "OP2 STOPPED 1");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-21 E3 로그인 버전을 확인한 직후 계정이 재개되고 새로 배정되면, 이전 로그인의 목록에는 그 건이 나오지 않는다")
    void listsWhileReassigning() {
        CountDownLatch isLocked = new CountDownLatch(1);

        // 목록은 로그인 버전 3을 확인한 뒤 건을 읽으려다 기다리고, 그사이 버전 5에 새로 배정된다
        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> transaction.execute(tx -> {
                    jdbc.sql("LOCK TABLE ops_case IN ACCESS EXCLUSIVE MODE").update();
                    isLocked.countDown();
                    waitUntilSomeoneIsBlocked();
                    applyOperatorState.execute(OperatorState.of("OP1", "ACTIVE", 5L));
                    return assignCase.execute(AssignCaseTest.command("C1", "OP1", 2));
                }),
                () -> {
                    isLocked.await();
                    return listMyCases
                            .execute(OperatorAccessTest.mine("OP1", 3L))
                            .items();
                });

        assertThat(errors(outcomes)).isEmpty();
        assertThat(fixture.texts("SELECT assignee_id || ' ' || assignee_version FROM ops_case"))
                .containsExactly("OP1 5");
        assertThat(outcomes.getLast().value()).isEqualTo(List.of());
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }

    private Object restart() {
        return restartDiffRefund.execute(OperatorAccessTest.restart("C1", "OP1", 3L, 1));
    }

    private Object failAgain() {
        applyDiffRefundResult.execute(result("A1:2:2", new Failed("REF-2", 100, "CANCEL_DECLINED", null)));
        return "실패";
    }

    private Object reconcile() {
        reconcileOperatorCopies.execute();
        return "대조";
    }

    private Object alertUnconfirmed(DiffRefund restarted) {
        transaction.executeWithoutResult(status -> diffRefundCases.alertUnconfirmed(restarted, START));
        return "알림";
    }

    private Callable<Object> stop(String accountId, long stateVersion) {
        return () -> {
            applyOperatorState.execute(OperatorState.of(accountId, "STOPPED", stateVersion));
            return "중지";
        };
    }

    /** 업무 오류의 코드. 교착이나 제약 위반 같은 다른 예외는 시험을 실패시킨다. */
    private static List<Object> errors(List<Outcome<Object>> outcomes) {
        return outcomes.stream()
                .map(Outcome::error)
                .filter(Objects::nonNull)
                .map(error -> {
                    assertThat(error).isInstanceOf(BusinessException.class);
                    return (Object) ((BusinessException) error).getErrorCode();
                })
                .toList();
    }
}
