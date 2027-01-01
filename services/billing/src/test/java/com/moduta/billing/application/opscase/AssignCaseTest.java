package com.moduta.billing.application.opscase;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.opscase.dto.AssignCaseCommand;
import com.moduta.billing.application.opscase.dto.AssignCaseResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

@BillingTest
class AssignCaseTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final String HISTORY = """
            SELECT concat_ws(' ', action, actor_type, actor_id, assign_seq, coalesce(from_assignee_id, '-'), to_assignee_id)
            FROM ops_case_history ORDER BY history_id""";

    @Autowired
    AssignCase assignCase;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addCase() {
        fixture.addOperator("OP1", "ACTIVE", 3);
        fixture.addOperator("OP2", "ACTIVE", 1);
        fixture.addCase("C1", "LATE_SUCCESS", "ORDER", "O1");
    }

    @Test
    @DisplayName("F-BIL-21 수동 확인 배정: 계정의 지금 버전으로 배정하고 새 담당자에게 알린다. 같은 요청이 다시 와도 한 번만 배정한다")
    void assigns() {
        AssignCaseResult first = assignCase.execute(command("C1", "OP1", 0));
        clock.advance(Duration.ofMinutes(1));
        AssignCaseResult repeated = assignCase.execute(command("C1", "OP1", 0));

        assertThat(first)
                .extracting(
                        AssignCaseResult::getCaseId,
                        AssignCaseResult::getAssigneeId,
                        AssignCaseResult::getAssigneeVersion,
                        AssignCaseResult::getAssignSeq)
                .containsExactly("C1", "OP1", 3L, 1L);
        assertThat(first.getAssignedAt()).isEqualTo(START);
        assertThat(repeated).usingRecursiveComparison().isEqualTo(first);
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("assignee_id", "OP1")
                .containsEntry("assignee_version", 3L)
                .containsEntry("assigned_by", "M1")
                .containsEntry("assign_seq", 1L)
                .containsEntry("status", "OPEN");
        assertThat(fixture.texts(HISTORY)).containsExactly("ASSIGNED MASTER M1 1 - OP1");
        assertThat(OutboxEvents.all(jdbc)).singleElement().satisfies(alert -> {
            assertThat(alert.topic()).isEqualTo("central.billing.alert-requested");
            assertThat(alert.messageKey()).isEqualTo("C1");
            assertThat(alert.tenantId()).isEqualTo("001");
            assertThat(alert.payload()).isEqualTo(JSON.readTree("""
                    {"alertType":"BIL_MANUAL_CHECK","target":"BILLING_OPERATOR","targetRoles":["BILLING_OPERATOR"],
                     "targetTenantId":"001","assigneeId":"OP1","assigneeVersion":3,"assignSeq":1,
                     "assignAction":"ASSIGNED","previousAssigneeId":null,
                     "occurredAt":"2026-12-24T09:00:00+09:00","validUntil":"2026-12-25T09:00:00+09:00",
                     "priority":"NORMAL","causeId":"C1","businessId":"C1","params":{"caseType":"LATE_SUCCESS"}}"""));
        });
    }

    @Test
    @DisplayName("F-BIL-21 수동 확인 배정: 다른 계정으로 바꾸면 새 담당자에게만 알리고 이전 담당자를 함께 적는다")
    void reassigns() {
        fixture.assignCase("C1", "OP1", 3);

        assignCase.execute(command("C1", "OP2", 1));

        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("assignee_id", "OP2")
                .containsEntry("assignee_version", 1L)
                .containsEntry("assign_seq", 2L);
        assertThat(fixture.texts(HISTORY)).containsExactly("ASSIGNED MASTER M1 2 OP1 OP2");
        assertThat(alerts()).containsExactly("REASSIGNED 2 OP2 OP1");
    }

    @Test
    @DisplayName("API-BIL-15 지금 담당자를 다시 지정하면 순서만 올려 다시 알리고, 순서가 더 오른 뒤에 온 처음 요청은 충돌로 답한다")
    void assignsAgain() {
        fixture.assignCase("C1", "OP1", 3);

        assignCase.execute(command("C1", "OP1", 1));

        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("assign_seq", 2L);
        assertThat(alerts()).containsExactly("ASSIGNED 2 OP1 ");

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> assignCase.execute(command("C1", "OP1", 0)))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_ASSIGN_SEQ_CONFLICT));
        assertThat(alerts()).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-21 수동 확인 배정·E3 중지됐거나 막혔거나 사본에 없는 계정에는 배정하지 않는다")
    void rejectsInactiveOperator() {
        fixture.addOperator("OP3", "STOPPED", 2);
        jdbc.sql("UPDATE billing_operator SET is_blocked = true WHERE account_id = 'OP2'")
                .update();

        for (String accountId : List.of("OP2", "OP3", "OP9")) {
            rejects(command("C1", accountId, 0), BillingErrorCode.BIL_OPERATOR_NOT_ACTIVE);
        }
    }

    @Test
    @DisplayName("API-BIL-15 읽은 뒤 배정이 바뀌었거나, 닫혔거나, 배정 대상이 아닌 건이면 배정하지 않는다")
    void rejectsChangedCase() {
        rejects(command("C9", "OP1", 0), BillingErrorCode.BIL_CASE_NOT_FOUND);
        rejects(command("C1", "OP1", 1), BillingErrorCode.BIL_ASSIGN_SEQ_CONFLICT);

        jdbc.sql("UPDATE ops_case SET status = 'CLOSED', closed_at = opened_at").update();
        rejects(command("C1", "OP1", 0), BillingErrorCode.BIL_CASE_CLOSED);

        jdbc.sql("UPDATE ops_case SET handling = 'ROOT'").update();
        rejects(command("C1", "OP1", 0), BillingErrorCode.BIL_CASE_NOT_FOUND);
    }

    private void rejects(AssignCaseCommand command, BillingErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> assignCase.execute(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(expected));
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("assignee_id", null)
                .containsEntry("assign_seq", 0L);
        assertThat(fixture.count("outbox_event")).isZero();
    }

    private List<String> alerts() {
        return OutboxEvents.ofType(jdbc, "EV-BIL-03").stream()
                .map(event -> event.payload())
                .map(alert -> "%s %s %s %s"
                        .formatted(
                                alert.get("assignAction").asString(),
                                alert.get("assignSeq").asString(),
                                alert.get("assigneeId").asString(),
                                alert.get("previousAssigneeId").asString("")))
                .toList();
    }

    static AssignCaseCommand command(String caseId, String accountId, long expectedAssignSeq) {
        return AssignCaseCommand.builder()
                .caseId(caseId)
                .masterId("M1")
                .assigneeId(accountId)
                .expectedAssignSeq(expectedAssignSeq)
                .build();
    }
}
