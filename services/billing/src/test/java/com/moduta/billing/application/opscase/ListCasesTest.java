package com.moduta.billing.application.opscase;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.opscase.dto.CaseCursor;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.ListCasesQuery;
import com.moduta.billing.application.opscase.dto.ListMyCasesQuery;
import com.moduta.billing.application.opscase.dto.OperatorCursor;
import com.moduta.billing.application.opscase.dto.OperatorResult;
import com.moduta.billing.domain.opscase.AssignState;
import com.moduta.common.core.response.PageSlice;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@BillingTest
class ListCasesTest {

    @Autowired
    ListCases listCases;

    @Autowired
    ListMyCases listMyCases;

    @Autowired
    ListAssignableOperators listAssignableOperators;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    /** C1·C2는 배정 대기, C3은 OP1, C4는 OP2, C5는 OP1이 닫은 건, C6은 ROOT가 보는 건. 번호가 클수록 먼저 열렸다. */
    @BeforeEach
    void addCases() {
        fixture.addOperator("OP1", "ACTIVE", 3);
        fixture.addOperator("OP2", "ACTIVE", 1);
        for (int number = 1; number <= 6; number++) {
            fixture.addCase("C" + number, "LATE_SUCCESS", "ORDER", "O" + number);
            jdbc.sql("UPDATE ops_case SET opened_at = ? WHERE case_id = ?")
                    .param(START.minusMinutes(number))
                    .param("C" + number)
                    .update();
        }
        fixture.assignCase("C3", "OP1", 3);
        fixture.assignCase("C4", "OP2", 1);
        fixture.assignCase("C5", "OP1", 3);
        jdbc.sql("UPDATE ops_case SET status = 'CLOSED', closed_at = opened_at WHERE case_id = 'C5'")
                .update();
        jdbc.sql("UPDATE ops_case SET handling = 'ROOT' WHERE case_id = 'C6'").update();
    }

    @Test
    @DisplayName("API-BIL-14 배정 상태마다 열린 배정 대상만 연 시각 순서로 주고 다음 쪽을 잇는다")
    void listsByState() {
        assertThat(numbers(list(AssignState.WAITING, null, 20))).containsExactly("C2", "C1");
        assertThat(numbers(list(AssignState.ASSIGNED, null, 20))).containsExactly("C4", "C3");

        PageSlice<CaseSummaryResult, CaseCursor> first = list(AssignState.ALL, null, 3);
        assertThat(numbers(first)).containsExactly("C4", "C3", "C2");
        PageSlice<CaseSummaryResult, CaseCursor> second = list(AssignState.ALL, first.nextKey(), 3);
        assertThat(numbers(second)).containsExactly("C1");
        assertThat(second.nextKey()).isNull();
    }

    @Test
    @DisplayName("API-BIL-14 같은 시각에 열린 건이 쪽의 경계에 걸려도 빠지거나 겹치지 않는다")
    void listsSameOpenedAt() {
        jdbc.sql("UPDATE ops_case SET opened_at = ?").param(START).update();

        PageSlice<CaseSummaryResult, CaseCursor> first = list(AssignState.ALL, null, 2);
        PageSlice<CaseSummaryResult, CaseCursor> second = list(AssignState.ALL, first.nextKey(), 2);

        assertThat(numbers(first)).containsExactly("C1", "C2");
        assertThat(numbers(second)).containsExactly("C3", "C4");
    }

    @Test
    @DisplayName("API-BIL-16 본인에게 배정된 열린 건만 준다")
    void listsMine() {
        PageSlice<CaseSummaryResult, CaseCursor> page = listMyCases.execute(ListMyCasesQuery.builder()
                .operatorId("OP1")
                .loginVersion(3L)
                .size(20)
                .build());

        assertThat(page.items()).singleElement().satisfies(mine -> {
            assertThat(mine.getCaseId()).isEqualTo("C3");
            assertThat(mine.getCaseType()).isEqualTo("LATE_SUCCESS");
            assertThat(mine.getTenantId()).isEqualTo("001");
            assertThat(mine.getAssignSeq()).isEqualTo(1);
            assertThat(mine.getAssignedAt()).isEqualTo(START);
            assertThat(mine.getOpenedAt()).isEqualTo(START.minusMinutes(3));
        });
    }

    @Test
    @DisplayName("API-BIL-26·D-BIL-52 사용 중이고 막히지 않은 담당 계정을 열린 배정 수와 함께 계정 번호 순서로 준다")
    void listsOperators() {
        fixture.addOperator("OP3", "STOPPED", 2);
        fixture.addOperator("OP4", "ACTIVE", 2);
        fixture.addOperator("OP5", "ACTIVE", 7);
        jdbc.sql("UPDATE billing_operator SET is_blocked = true WHERE account_id = 'OP4'")
                .update();

        PageSlice<OperatorResult, OperatorCursor> first = listAssignableOperators.execute(null, 2);
        PageSlice<OperatorResult, OperatorCursor> second = listAssignableOperators.execute(first.nextKey(), 2);

        assertThat(texts(first)).containsExactly("OP1 3 1", "OP2 1 1");
        assertThat(texts(second)).containsExactly("OP5 7 0");
        assertThat(second.nextKey()).isNull();
        assertThat(second.items().getFirst().getSyncedAt()).isEqualTo(START);
    }

    private PageSlice<CaseSummaryResult, CaseCursor> list(AssignState state, @Nullable CaseCursor after, int size) {
        return listCases.execute(ListCasesQuery.builder()
                .assignState(state)
                .after(after)
                .size(size)
                .build());
    }

    private static List<String> numbers(PageSlice<CaseSummaryResult, CaseCursor> page) {
        return page.items().stream().map(CaseSummaryResult::getCaseId).toList();
    }

    private static List<String> texts(PageSlice<OperatorResult, OperatorCursor> page) {
        return page.items().stream()
                .map(operator -> "%s %d %d"
                        .formatted(operator.getAccountId(), operator.getStateVersion(), operator.getOpenCaseCount()))
                .toList();
    }
}
