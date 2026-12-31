package com.moduta.billing.application.opscase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.opscase.dto.CloseMyCaseCommand;
import com.moduta.billing.application.opscase.dto.ListMyCasesQuery;
import com.moduta.billing.application.opscase.dto.RestartDiffRefundCommand;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 결과 불일치 건 C1과 차액 환불 실패 건 C2가 담당 계정 OP1의 버전 3에 배정돼 있다. */
@BillingTest
class OperatorAccessTest {

    @Autowired
    ListMyCases listMyCases;

    @Autowired
    GetMyCase getMyCase;

    @Autowired
    CloseMyCase closeMyCase;

    @Autowired
    RestartDiffRefund restartDiffRefund;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addCases() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addDiffRefund("A1", "FAILED", 0, null);
        fixture.addOperator("OP1", "ACTIVE", 3);
        fixture.addCase("C1", "RESULT_MISMATCH", "DIFF_REFUND", "A1:2:1");
        fixture.addCase("C2", "DIFF_REFUND_FAILED", "DIFF_REFUND", "A1:2:1");
        fixture.assignCase("C1", "OP1", 3);
        fixture.assignCase("C2", "OP1", 3);
    }

    @Test
    @DisplayName("F-BIL-21 E3·D-BIL-42 로그인, 사본, 배정의 계정 상태 버전이 모두 같으면 본인 건을 본다")
    void allows() {
        assertThatCode(() -> listMyCases.execute(mine("OP1", 3L))).doesNotThrowAnyException();
        assertThatCode(() -> getMyCase.execute("C1", "OP1", 3L)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE billing_operator SET status = 'STOPPED'",
                "UPDATE billing_operator SET is_blocked = true",
                "UPDATE billing_operator SET state_version = 4",
                "DELETE FROM billing_operator"
            })
    @DisplayName("F-BIL-21 E3 담당 계정이 중지됐거나, 막혔거나, 로그인한 뒤 버전이 올랐거나, 사본에 없으면 보지도 처리하지도 못한다")
    void rejectsChangedOperator(String change) {
        jdbc.sql(change).update();

        rejects(() -> listMyCases.execute(mine("OP1", 3L)), BillingErrorCode.BIL_OPERATOR_NOT_ALLOWED);
        rejectsHandling("OP1", 3L);
    }

    @Test
    @DisplayName("F-BIL-21 E3 로그인 당시의 버전이 오지 않았거나 사본보다 앞서면 거절한다")
    void rejectsLoginVersion() {
        for (@Nullable Long loginVersion : new Long[] {null, 2L, 4L}) {
            rejects(() -> listMyCases.execute(mine("OP1", loginVersion)), BillingErrorCode.BIL_OPERATOR_NOT_ALLOWED);
            rejectsHandling("OP1", loginVersion);
        }
    }

    @Test
    @DisplayName("F-BIL-21 E3 재개된 계정이 새로 로그인해도 중지되기 전의 배정으로는 처리하지 못한다")
    void rejectsOldAssignment() {
        jdbc.sql("UPDATE billing_operator SET state_version = 5").update();

        assertThatCode(() -> listMyCases.execute(mine("OP1", 5L))).doesNotThrowAnyException();
        rejectsHandling("OP1", 5L);
    }

    @Test
    @DisplayName("F-BIL-21 E3 다른 담당자에게 넘어갔거나 배정이 풀린 건은 이전 담당자가 보지도 처리하지도 못한다")
    void rejectsPreviousAssignee() {
        fixture.addOperator("OP2", "ACTIVE", 3);
        rejectsHandling("OP2", 3L);

        jdbc.sql("""
                UPDATE ops_case
                SET assignee_id = NULL, assignee_version = NULL, assigned_by = NULL, assigned_at = NULL
                """).update();
        rejectsHandling("OP1", 3L);
    }

    @Test
    @DisplayName("API-BIL-17·18·19 없는 건이거나 배정 대상이 아닌 건이면 찾지 못한 것으로 답한다")
    void rejectsMissing() {
        jdbc.sql("""
                UPDATE ops_case
                SET handling = 'ROOT', assignee_id = NULL, assignee_version = NULL, assigned_by = NULL, assigned_at = NULL
                """).update();

        for (String caseId : List.of("C1", "C9")) {
            rejects(() -> getMyCase.execute(caseId, "OP1", 3L), BillingErrorCode.BIL_CASE_NOT_FOUND);
            rejects(() -> closeMyCase.execute(close(caseId, "OP1", 3L)), BillingErrorCode.BIL_CASE_NOT_FOUND);
            rejects(
                    () -> restartDiffRefund.execute(restart(caseId, "OP1", 3L, 1)),
                    BillingErrorCode.BIL_CASE_NOT_FOUND);
        }
    }

    private void rejectsHandling(String operatorId, @Nullable Long loginVersion) {
        rejects(() -> getMyCase.execute("C1", operatorId, loginVersion), BillingErrorCode.BIL_OPERATOR_NOT_ALLOWED);
        rejects(
                () -> closeMyCase.execute(close("C1", operatorId, loginVersion)),
                BillingErrorCode.BIL_OPERATOR_NOT_ALLOWED);
        rejects(
                () -> restartDiffRefund.execute(restart("C2", operatorId, loginVersion, 1)),
                BillingErrorCode.BIL_OPERATOR_NOT_ALLOWED);
        assertThat(fixture.texts("SELECT status FROM ops_case")).containsOnly("OPEN");
        assertThat(fixture.count("ops_case_history")).isZero();
        assertThat(fixture.count("diff_refund")).isOne();
    }

    private static void rejects(ThrowingCallable call, BillingErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private static ListMyCasesQuery mine(String operatorId, @Nullable Long loginVersion) {
        return ListMyCasesQuery.builder()
                .operatorId(operatorId)
                .loginVersion(loginVersion)
                .size(20)
                .build();
    }

    static CloseMyCaseCommand close(String caseId, String operatorId, @Nullable Long loginVersion) {
        return CloseMyCaseCommand.builder()
                .caseId(caseId)
                .operatorId(operatorId)
                .loginVersion(loginVersion)
                .checkResult("payment에서 승인이 취소된 것을 확인")
                .reason("추가 조치 없음")
                .build();
    }

    static RestartDiffRefundCommand restart(
            String caseId, String operatorId, @Nullable Long loginVersion, int expectedAttemptSeq) {
        return RestartDiffRefundCommand.builder()
                .caseId(caseId)
                .operatorId(operatorId)
                .loginVersion(loginVersion)
                .expectedAttemptSeq(expectedAttemptSeq)
                .checkResult("앞 시도가 환불되지 않은 것을 확인")
                .reason("카드사 장애가 끝나 다시 요청")
                .build();
    }
}
