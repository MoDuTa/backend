package com.moduta.billing.application.opscase;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.domain.opscase.OperatorState;
import com.moduta.common.event.testing.OutboxEvents;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** 담당 계정 OP1의 버전 3에 C1·C2가, OP2에 C3이 배정돼 있다. C4는 OP1이 이미 닫았다. */
@BillingTest
class ApplyOperatorStateTest {

    static final String OPERATORS = """
            SELECT account_id || ' ' || status || ' ' || state_version || CASE WHEN is_blocked THEN ' 막힘' ELSE '' END
            FROM billing_operator ORDER BY 1""";
    static final String CASES =
            "SELECT case_id || ' ' || coalesce(assignee_id, '-') || ' ' || assign_seq FROM ops_case ORDER BY 1";
    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    ApplyOperatorState applyOperatorState;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addCases() {
        fixture.addOperator("OP1", "ACTIVE", 3);
        fixture.addOperator("OP2", "ACTIVE", 1);
        for (int number = 1; number <= 4; number++) {
            fixture.addCase("C" + number, "LATE_SUCCESS", "ORDER", "O" + number);
            fixture.assignCase("C" + number, number == 3 ? "OP2" : "OP1", number == 3 ? 1 : 3);
        }
        jdbc.sql("UPDATE ops_case SET status = 'CLOSED', closed_at = opened_at WHERE case_id = 'C4'")
                .update();
    }

    @Test
    @DisplayName("F-BIL-21 담당자 상태 확인: 중지되면 열린 배정을 모두 풀고 건마다 한 번 전한다. 닫은 건과 다른 담당자의 건은 그대로다")
    void releasesStopped() {
        applyOperatorState.execute(OperatorState.of("OP1", "STOPPED", 4L));
        applyOperatorState.execute(OperatorState.of("OP1", "STOPPED", 4L));

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 STOPPED 4", "OP2 ACTIVE 1");
        assertThat(fixture.texts(CASES)).containsExactly("C1 - 2", "C2 - 2", "C3 OP2 1", "C4 OP1 1");
        assertThat(fixture.texts("""
                SELECT concat_ws(' ', case_id, action, actor_type, assign_seq, from_assignee_id, coalesce(to_assignee_id, '-'))
                FROM ops_case_history ORDER BY 1""")).containsExactly("C1 RELEASED SYSTEM 2 OP1 -", "C2 RELEASED SYSTEM 2 OP1 -");
        assertThat(OutboxEvents.all(jdbc)).hasSize(2);
        assertThat(OutboxEvents.all(jdbc).getFirst().payload()).isEqualTo(JSON.readTree("""
                {"alertType":"BIL_MANUAL_CHECK","target":"BILLING_OPERATOR","targetRoles":["BILLING_OPERATOR"],
                 "targetTenantId":"001","assigneeId":null,"assigneeVersion":null,"assignSeq":2,
                 "assignAction":"RELEASED","previousAssigneeId":"OP1",
                 "occurredAt":"2026-12-24T09:00:00+09:00","validUntil":"2026-12-25T09:00:00+09:00",
                 "priority":"NORMAL","causeId":"C1","businessId":"C1","params":{"caseType":"LATE_SUCCESS"}}"""));
    }

    @Test
    @DisplayName("F-BIL-21 E3·D-BIL-42 중지를 놓치고 재개만 받아도 이전 배정을 풀고, 늦게 온 중지는 버린다")
    void releasesWhenStopMissed() {
        applyOperatorState.execute(OperatorState.of("OP1", "ACTIVE", 5L));
        applyOperatorState.execute(OperatorState.of("OP1", "STOPPED", 4L));

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 ACTIVE 5", "OP2 ACTIVE 1");
        assertThat(fixture.texts(CASES)).containsExactly("C1 - 2", "C2 - 2", "C3 OP2 1", "C4 OP1 1");
    }

    @Test
    @DisplayName("F-BIL-21 담당자 상태 확인: 처음 발급된 계정은 사본에 더한다")
    void addsIssued() {
        applyOperatorState.execute(OperatorState.of("OP3", "ACTIVE", 1L));

        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 ACTIVE 3", "OP2 ACTIVE 1", "OP3 ACTIVE 1");
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-21 담당자 상태 확인: 같은 버전에 다른 상태가 오면 사본을 두고 막으며, 더 큰 버전이 오면 푼다")
    void blocksConflicting() {
        applyOperatorState.execute(OperatorState.of("OP1", "STOPPED", 3L));
        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 ACTIVE 3 막힘", "OP2 ACTIVE 1");
        assertThat(fixture.texts(CASES)).contains("C1 OP1 1", "C2 OP1 1");

        applyOperatorState.execute(OperatorState.of("OP1", "ACTIVE", 4L));
        assertThat(fixture.texts(OPERATORS)).containsExactly("OP1 ACTIVE 4", "OP2 ACTIVE 1");
    }
}
