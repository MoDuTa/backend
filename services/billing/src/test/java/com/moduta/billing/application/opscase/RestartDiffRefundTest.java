package com.moduta.billing.application.opscase;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.ApplyDiffRefundResult;
import com.moduta.billing.application.charge.CheckDiffRefunds;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Outcome;
import com.moduta.billing.application.opscase.dto.AssignCaseResult;
import com.moduta.billing.application.opscase.dto.RestartDiffRefundResult;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 대여 A1의 정정으로 100원을 돌려주는 첫 시도 A1:2:1이 실패해, 담당 계정 OP1이 건을 맡고 있다. */
@BillingTest
class RestartDiffRefundTest {

    private static final Failed FAILED = new Failed("REF-2", 100, "CANCEL_DECLINED", "NOT_APPROVED");
    private static final String ATTEMPTS =
            "SELECT refund_reason_id || ' ' || status FROM diff_refund ORDER BY attempt_seq";
    private static final String CASES =
            "SELECT target_id || ' ' || status || ' ' || coalesce(assignee_id, '-') || ' ' || assign_seq FROM ops_case";

    @Autowired
    RestartDiffRefund restartDiffRefund;

    @Autowired
    AssignCase assignCase;

    @Autowired
    ApplyDiffRefundResult applyDiffRefundResult;

    @Autowired
    CheckDiffRefunds checkDiffRefunds;

    @Autowired
    PaymentPort payments;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    private String caseId = "";

    @BeforeEach
    void addFailure() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addDiffRefund("A1", "REQUESTED", 0, START);
        applyDiffRefundResult.execute(result("A1:2:1", new Failed("REF-1", 100, "CANCEL_DECLINED", "ANOMALY")));
        caseId = fixture.texts("SELECT case_id FROM ops_case").getFirst();
        fixture.addOperator("OP1", "ACTIVE", 3);
        fixture.assignCase(caseId, "OP1", 3);
    }

    @Test
    @DisplayName("F-BIL-21 3단계 실패가 확정되면 다음 순번으로 같은 금액의 새 시도를 저장하고, 다시 눌러도 하나만 만든다")
    void restarts() {
        RestartDiffRefundResult first = restart(1);
        RestartDiffRefundResult repeated = restart(1);

        assertThat(first.isCreated()).isTrue();
        assertThat(repeated.isCreated()).isFalse();
        assertThat(repeated)
                .usingRecursiveComparison()
                .ignoringFields("isCreated")
                .isEqualTo(first);
        assertThat(first.getRefundReasonId()).isEqualTo("A1:2:2");
        assertThat(first.getAttemptSeq()).isEqualTo(2);
        assertThat(first.getAmount()).isEqualTo(100);
        assertThat(first.getStatus()).isEqualTo("WAITING");
        assertThat(fixture.row("SELECT * FROM diff_refund WHERE attempt_seq = 2"))
                .containsEntry("payment_id", "PAY-A1")
                .containsEntry("payment_item_id", "ITEM-A1")
                .containsEntry("amount", 100)
                .containsEntry("restarted_by", "OP1");
        assertThat(fixture.texts(ATTEMPTS)).containsExactly("A1:2:1 FAILED", "A1:2:2 WAITING");
        assertThat(fixture.row("SELECT * FROM charge_correction"))
                .containsEntry("status", "REFUND_WAIT")
                .containsEntry("attempt_seq", 2);
        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("refund_requested_total", 100)
                .containsEntry("refunded_total", 0);
        assertThat(fixture.texts(CASES)).containsExactly("A1:2:1 OPEN OP1 1");
        assertThat(fixture.texts("""
                SELECT concat_ws('|', action, actor_id, coalesce(check_result, '-'), coalesce(reason, '-'))
                FROM ops_case_history WHERE actor_type = 'OPERATOR' ORDER BY history_id"""))
                .containsExactly("CHECKED|OP1|앞 시도가 환불되지 않은 것을 확인|-", "RESTARTED|OP1|-|카드사 장애가 끝나 다시 요청");
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-21 3단계·D-BIL-51 다시 시작한 시도를 새 번호로 요청하고, 완료되면 건을 시스템이 닫는다")
    void completesRestarted() {
        restart(1);
        when(payments.requestRefund("A1:2:2", "PAY-A1", "ITEM-A1", 100))
                .thenReturn(Optional.of(result("A1:2:2", new Completed("REF-2", 100, 100, 0, START))));

        checkDiffRefunds.execute();

        verify(payments).requestRefund(any(), any(), any(), anyInt());
        assertThat(fixture.texts(ATTEMPTS)).containsExactly("A1:2:1 FAILED", "A1:2:2 COMPLETED");
        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "REFUNDED");
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("refunded_total", 100);
        assertThat(fixture.texts(CASES)).containsExactly("A1:2:1 CLOSED OP1 1");
        rejects(1, BillingErrorCode.BIL_CASE_CLOSED);
    }

    @Test
    @DisplayName("F-BIL-19 3단계·D-BIL-68 다시 시작한 시도가 또 실패하면 같은 건의 순서를 올려 같은 담당자에게 한 번 다시 알린다")
    void failsAgain() {
        restart(1);
        clock.advance(Duration.ofMinutes(5));

        applyDiffRefundResult.execute(result("A1:2:2", FAILED));
        applyDiffRefundResult.execute(result("A1:2:2", FAILED));

        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "MANUAL");
        assertThat(fixture.texts(CASES)).containsExactly("A1:2:1 OPEN OP1 2");
        assertThat(fixture.texts("""
                SELECT concat_ws(' ', actor_type, assign_seq, from_assignee_id, to_assignee_id)
                FROM ops_case_history WHERE action = 'ASSIGNED'""")).containsExactly("SYSTEM 2 OP1 OP1");
        assertThat(OutboxEvents.all(jdbc)).singleElement().satisfies(event -> {
            assertThat(event.payload().get("alertType").asString()).isEqualTo("BIL_MANUAL_CHECK");
            assertThat(event.payload().get("assignAction").asString()).isEqualTo("ASSIGNED");
            assertThat(event.payload().get("assigneeId").asString()).isEqualTo("OP1");
            assertThat(event.payload().get("assigneeVersion").asLong()).isEqualTo(3);
            assertThat(event.payload().get("assignSeq").asLong()).isEqualTo(2);
            assertThat(event.payload().get("previousAssigneeId").isNull()).isTrue();
            assertThat(event.payload().get("occurredAt").asString()).isEqualTo("2026-12-24T09:05:00+09:00");
        });

        // 순서가 오르기 전의 목록을 보고 온 재배정과 재시작은 받지 않는다
        fixture.addOperator("OP2", "ACTIVE", 1);
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> assignCase.execute(AssignCaseTest.command(caseId, "OP2", 1)))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_ASSIGN_SEQ_CONFLICT));
        rejects(1, BillingErrorCode.BIL_ATTEMPT_SEQ_CONFLICT);
        assertThat(restart(2).getRefundReasonId()).isEqualTo("A1:2:3");
    }

    @Test
    @DisplayName("F-BIL-19 3단계·D-BIL-68 배정이 풀린 뒤 또 실패하면 배정 대기로 두고, 새로 배정할 때 그 담당자에게만 알린다")
    void failsAgainWithoutAssignee() {
        restart(1);
        jdbc.sql("""
                UPDATE ops_case
                SET assignee_id = NULL, assignee_version = NULL, assigned_by = NULL, assigned_at = NULL, assign_seq = 2
                """).update();

        applyDiffRefundResult.execute(result("A1:2:2", FAILED));

        assertThat(fixture.texts(CASES)).containsExactly("A1:2:1 OPEN - 2");
        assertThat(fixture.count("outbox_event")).isZero();

        fixture.addOperator("OP2", "ACTIVE", 1);
        assignCase.execute(AssignCaseTest.command(caseId, "OP2", 2));
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .singleElement()
                .satisfies(event ->
                        assertThat(event.payload().get("assigneeId").asString()).isEqualTo("OP2"));
    }

    @Test
    @DisplayName("API-BIL-19 앞 시도가 실패로 확정되지 않았거나 순번이 다르면 새 시도를 만들지 않는다")
    void rejectsUnconfirmed() {
        rejects(2, BillingErrorCode.BIL_ATTEMPT_SEQ_CONFLICT);

        restart(1);
        rejects(2, BillingErrorCode.BIL_DIFF_REFUND_NOT_FAILED);
        rejects(3, BillingErrorCode.BIL_ATTEMPT_SEQ_CONFLICT);
        assertThat(fixture.count("diff_refund")).isEqualTo(2);
    }

    @Test
    @DisplayName("API-BIL-19 차액 환불 실패 건이 아니면 다시 시작하지 않는다")
    void rejectsOtherType() {
        jdbc.sql("UPDATE ops_case SET case_type = 'RESULT_MISMATCH'").update();

        rejects(1, BillingErrorCode.BIL_CASE_TYPE_MISMATCH);
        assertThat(fixture.count("diff_refund")).isOne();
    }

    @Test
    @DisplayName("F-BIL-21 E2 다시 시작한 시도의 결과를 20분 넘게 모르면 ROOT와 담당자에게 한 번씩 알리고 확인을 계속한다")
    void alertsUnconfirmed() {
        restart(1);
        checkDiffRefunds.execute();

        clock.advance(Duration.ofMinutes(20));
        checkDiffRefunds.execute();
        clock.advance(Duration.ofHours(1));
        checkDiffRefunds.execute();

        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).singleElement().satisfies(event -> {
            assertThat(event.messageKey()).isEqualTo(caseId);
            assertThat(event.payload().get("alertType").asString()).isEqualTo("BIL_DIFF_REFUND_UNCONFIRMED");
            assertThat(event.payload().get("assigneeId").asString()).isEqualTo("OP1");
            assertThat(event.payload().get("assigneeVersion").asLong()).isEqualTo(3);
            assertThat(event.payload().get("assignSeq").asLong()).isEqualTo(1);
            assertThat(event.payload().get("assignAction").isNull()).isTrue();
            assertThat(event.payload().get("params").get("refundReasonId").asString())
                    .isEqualTo("A1:2:2");
        });
        assertThat(fixture.texts(ATTEMPTS)).containsExactly("A1:2:1 FAILED", "A1:2:2 REQUESTED");
    }

    @Test
    @DisplayName("API-BIL-15·D-BIL-68 지금 담당자를 다시 지정하기 직전에 또 실패했으면 그 재알림으로 답하고 두 번 알리지 않는다")
    void reassignsAfterFailingAgain() {
        restart(1);
        applyDiffRefundResult.execute(result("A1:2:2", FAILED));

        clock.advance(Duration.ofMinutes(1));
        AssignCaseResult answer = assignCase.execute(AssignCaseTest.command(caseId, "OP1", 1));

        assertThat(answer.getAssignSeq()).isEqualTo(2);
        assertThat(answer.getAssignedAt()).isEqualTo(START);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
        assertThat(fixture.texts(
                        "SELECT actor_type || ' ' || assign_seq FROM ops_case_history WHERE action = 'ASSIGNED'"))
                .containsExactly("SYSTEM 2");
    }

    @Test
    @DisplayName("F-BIL-21 E2 담당자에게는 환불 시도마다 한 번 알린다")
    void alertsEachAttempt() {
        restart(1);
        checkDiffRefunds.execute();
        clock.advance(Duration.ofMinutes(20));
        checkDiffRefunds.execute();
        applyDiffRefundResult.execute(result("A1:2:2", FAILED));

        restart(2);
        checkDiffRefunds.execute();
        clock.advance(Duration.ofMinutes(20));
        checkDiffRefunds.execute();

        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .extracting(event -> event.payload().get("alertType").asString() + " "
                        + event.payload().get("assignSeq").asString())
                .containsExactly(
                        "BIL_DIFF_REFUND_UNCONFIRMED 1", "BIL_MANUAL_CHECK 2", "BIL_DIFF_REFUND_UNCONFIRMED 2");
    }

    @Test
    @DisplayName("F-BIL-21 E2 알릴 때 처리할 수 있는 담당자가 없으면 넘기고, 다시 배정된 뒤의 확인에서 알린다")
    void alertsAfterAssigned() {
        restart(1);
        checkDiffRefunds.execute();
        clock.advance(Duration.ofMinutes(20));
        for (String change : List.of("status = 'STOPPED'", "is_blocked = true", "state_version = 4")) {
            jdbc.sql("UPDATE billing_operator SET status = 'ACTIVE', is_blocked = false, state_version = 3")
                    .update();
            jdbc.sql("UPDATE billing_operator SET " + change).update();
            checkDiffRefunds.execute();
            clock.advance(Duration.ofHours(1));
        }
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).isEmpty();
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);

        fixture.assignCase(caseId, "OP1", 4);
        checkDiffRefunds.execute();

        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    private RestartDiffRefundResult restart(int expectedAttemptSeq) {
        return restartDiffRefund.execute(OperatorAccessTest.restart(caseId, "OP1", 3L, expectedAttemptSeq));
    }

    private void rejects(int expectedAttemptSeq, BillingErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> restart(expectedAttemptSeq))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    static ApplyRefundResultCommand result(String refundReasonId, Outcome outcome) {
        return ApplyRefundResultCommand.of(refundReasonId, "PAY-A1", "ITEM-A1", null, null, outcome);
    }
}
