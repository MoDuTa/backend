package com.moduta.billing.application.opscase;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.opscase.dto.CaseDetailResult;
import com.moduta.billing.application.opscase.dto.CaseDetailResult.DiffRefundResult;
import com.moduta.billing.application.opscase.dto.CaseDetailResult.History;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@BillingTest
class GetMyCaseTest {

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
    void addOperator() {
        fixture.addOperator("OP1", "ACTIVE", 3);
    }

    @Test
    @DisplayName("API-BIL-17·D-BIL-68 차액 환불 실패 건은 정정의 지금 시도와 원 결제를 주고, 다시 시작해도 대상 번호는 처음 실패한 시도다")
    void readsDiffRefundFailure() {
        addRefund("FAILED");
        jdbc.sql("UPDATE diff_refund SET fail_reason = 'CANCEL_DECLINED', decline_reason = 'ANOMALY'")
                .update();
        add("DIFF_REFUND_FAILED", "DIFF_REFUND", "A1:2:1");

        CaseDetailResult failed = get();
        assertThat(failed.getTargetId()).isEqualTo("A1:2:1");
        assertThat(failed.getUserId()).isEqualTo("U1");
        assertThat(failed.getTenantId()).isEqualTo("001");
        assertThat(failed.getStatus()).isEqualTo("OPEN");
        assertThat(failed.getAssignSeq()).isEqualTo(1);
        assertThat(failed.getPaymentId()).isEqualTo("PAY-A1");
        assertThat(failed.getPaymentItemId()).isEqualTo("ITEM-A1");
        assertThat(failed.getDiffRefund())
                .usingRecursiveComparison()
                .isEqualTo(DiffRefundResult.builder()
                        .rentalId("A1")
                        .revision(2)
                        .attemptSeq(1)
                        .refundReasonId("A1:2:1")
                        .amount(100)
                        .status("FAILED")
                        .failReason("CANCEL_DECLINED")
                        .declineReason("ANOMALY")
                        .build());

        restartDiffRefund.execute(OperatorAccessTest.restart("C1", "OP1", 3L, 1));

        CaseDetailResult restarted = get();
        assertThat(restarted.getTargetId()).isEqualTo("A1:2:1");
        DiffRefundResult current = Objects.requireNonNull(restarted.getDiffRefund());
        assertThat(current.getRefundReasonId()).isEqualTo("A1:2:2");
        assertThat(current.getAttemptSeq()).isEqualTo(2);
        assertThat(current.getStatus()).isEqualTo("WAITING");
        assertThat(current.getFailReason()).isNull();
        assertThat(restarted.getHistory())
                .extracting(History::getAction, History::getActorType, History::getActorId)
                .containsExactly(tuple("CHECKED", "OPERATOR", "OP1"), tuple("RESTARTED", "OPERATOR", "OP1"));
    }

    @Test
    @DisplayName("API-BIL-17 결과 불일치 건은 저장한 내용과 결과가 온 그 시도를 주고, 저장한 시도가 없으면 비운다")
    void readsMismatch() {
        addRefund("REQUESTED");
        add("RESULT_MISMATCH", "DIFF_REFUND", "A1:2:1");
        jdbc.sql("UPDATE ops_case SET detail = '{\"received\":{\"amount\":90},\"stored\":null}'")
                .update();

        CaseDetailResult known = get();
        assertThat(known.getDetail())
                .containsEntry("received", Map.of("amount", 90))
                .containsEntry("stored", null);
        assertThat(Objects.requireNonNull(known.getDiffRefund()).getStatus()).isEqualTo("REQUESTED");

        jdbc.sql("UPDATE ops_case SET target_id = 'A9:2:1'").update();
        CaseDetailResult unknown = get();
        assertThat(unknown.getDiffRefund()).isNull();
        assertThat(unknown.getPaymentId()).isNull();
        assertThat(unknown.getPaymentItemId()).isNull();
    }

    @Test
    @DisplayName("API-BIL-17 구매 주문, 미납 결제, 이용권 환불 건은 원 결제 번호를 주고, 항목 번호는 환불 건에만 있다")
    void readsPayments() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
        add("LATE_SUCCESS", "ORDER", "O1");
        assertThat(payment()).isEqualTo("PAY-1 null");

        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-2", false, "A1");
        target("ARREARS_PAYMENT", "Q1");
        assertThat(payment()).isEqualTo("PAY-2 null");
        jdbc.sql("UPDATE arrears_payment SET payment_id = NULL").update();
        assertThat(payment()).isEqualTo("null null");

        fixture.addPaidPass("P1", "U1", "001", null);
        fixture.addPassRefund("F1", "P1", "COMPLETED");
        target("PASS_REFUND", "F1");
        assertThat(payment()).isEqualTo("PAY-F1 ITEM-F1");
        assertThat(get().getDiffRefund()).isNull();
    }

    @Test
    @DisplayName("API-BIL-17 닫은 뒤에도 담당자가 대조 결과와 조치 사유를 일어난 순서로 본다")
    void readsClosed() {
        add("LATE_SUCCESS", "ORDER", "O9");
        closeMyCase.execute(OperatorAccessTest.close("C1", "OP1", 3L));

        CaseDetailResult closed = get();

        assertThat(closed.getStatus()).isEqualTo("CLOSED");
        assertThat(closed.getHistory())
                .usingRecursiveComparison()
                .isEqualTo(List.of(
                        history("CHECKED")
                                .checkResult("payment에서 승인이 취소된 것을 확인")
                                .build(),
                        history("CLOSED").reason("추가 조치 없음").build()));
    }

    @Test
    @DisplayName("API-BIL-17 이력은 시각이 뒤섞여도 남긴 순서로 준다")
    void readsHistoryInOrder() {
        add("LATE_SUCCESS", "ORDER", "O9");
        jdbc.sql("""
                INSERT INTO ops_case_history (case_id, action, actor_type, actor_id, assign_seq, occurred_at)
                VALUES ('C1', 'ASSIGNED', 'MASTER', 'M1', 1, :now), ('C1', 'RELEASED', 'SYSTEM', NULL, 2, :before),
                       ('C1', 'ASSIGNED', 'MASTER', 'M1', 3, :now)
                """).param("now", START).param("before", START.minusSeconds(1)).update();

        assertThat(get().getHistory())
                .extracting(History::getAction)
                .containsExactly("ASSIGNED", "RELEASED", "ASSIGNED");
    }

    private static History.HistoryBuilder history(String action) {
        return History.builder()
                .action(action)
                .actorType("OPERATOR")
                .actorId("OP1")
                .occurredAt(START.withOffsetSameInstant(ZoneOffset.UTC));
    }

    private void addRefund(String status) {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addDiffRefund("A1", status, 0, status.equals("FAILED") ? null : START);
    }

    private void add(String caseType, String targetType, String targetId) {
        fixture.addCase("C1", caseType, targetType, targetId);
        fixture.assignCase("C1", "OP1", 3);
    }

    private void target(String targetType, String targetId) {
        jdbc.sql("UPDATE ops_case SET target_type = ?, target_id = ?")
                .param(targetType)
                .param(targetId)
                .update();
    }

    private CaseDetailResult get() {
        return getMyCase.execute("C1", "OP1", 3L);
    }

    private String payment() {
        CaseDetailResult result = get();
        return result.getPaymentId() + " " + result.getPaymentItemId();
    }
}
