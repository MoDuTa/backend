package com.moduta.billing.application.opscase;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.opscase.dto.CloseMyCaseResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@BillingTest
class CloseMyCaseTest {

    private static final String HISTORY = """
            SELECT concat_ws('|', action, actor_type, actor_id, coalesce(check_result, '-'), coalesce(reason, '-'))
            FROM ops_case_history ORDER BY history_id""";

    @Autowired
    CloseMyCase closeMyCase;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @ParameterizedTest
    @ValueSource(strings = {"LATE_SUCCESS", "RESULT_MISMATCH"})
    @DisplayName("F-BIL-21 수동 확인 종료: 대조 결과와 사유를 남기고 닫으며, 다시 보내면 처음 닫은 결과를 준다")
    void closes(String caseType) {
        fixture.addOperator("OP1", "ACTIVE", 3);
        fixture.addCase("C1", caseType, "ORDER", "O1");
        fixture.assignCase("C1", "OP1", 3);

        CloseMyCaseResult first = closeMyCase.execute(OperatorAccessTest.close("C1", "OP1", 3L));
        clock.advance(Duration.ofMinutes(1));
        CloseMyCaseResult repeated = closeMyCase.execute(OperatorAccessTest.close("C1", "OP1", 3L));

        assertThat(first.closedAt()).isEqualTo(START);
        assertThat(repeated).isEqualTo(first);
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("status", "CLOSED")
                .containsEntry("assignee_id", "OP1");
        assertThat(fixture.texts(HISTORY))
                .containsExactly("CHECKED|OPERATOR|OP1|payment에서 승인이 취소된 것을 확인|-", "CLOSED|OPERATOR|OP1|-|추가 조치 없음");
    }

    @Test
    @DisplayName("F-BIL-21 수동 확인 종료·D-BIL-51 차액 환불 실패 건은 담당자가 닫지 못한다")
    void keepsDiffRefundFailure() {
        fixture.addOperator("OP1", "ACTIVE", 3);
        fixture.addCase("C1", "DIFF_REFUND_FAILED", "DIFF_REFUND", "A1:2:1");
        fixture.assignCase("C1", "OP1", 3);

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> closeMyCase.execute(OperatorAccessTest.close("C1", "OP1", 3L)))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_CASE_TYPE_MISMATCH));
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("status", "OPEN");
    }
}
