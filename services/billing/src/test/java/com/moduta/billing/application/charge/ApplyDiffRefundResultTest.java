package com.moduta.billing.application.charge;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Outcome;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** 대여 A1의 정정으로 100원을 돌려주는 시도 A1:2:1의 결과 */
@BillingTest
class ApplyDiffRefundResultTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final OffsetDateTime COMPLETED_AT = START.minusSeconds(3);
    private static final Completed COMPLETED = new Completed("REF-1", 100, 70, 30, COMPLETED_AT);
    private static final Failed FAILED = new Failed("REF-1", null, "CANCEL_DECLINED", "ANOMALY");

    @Autowired
    ApplyDiffRefundResult applyDiffRefundResult;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addArrears() {
        fixture.addArrears("A1", "U1", "001", 3_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"WAITING", "REQUESTED"})
    @DisplayName("F-BIL-19 2단계 완료되면 정정을 끝내고 돌려준 금액을 더해 시민에게 알리며, 다시 와도 한 번만 반영한다")
    void completes(String status) {
        fixture.addDiffRefund("A1", status, 0, START);

        applyDiffRefundResult.execute(result(COMPLETED));
        applyDiffRefundResult.execute(fromResponse(COMPLETED));

        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("payment_refund_id", "REF-1")
                .containsEntry("card_cancel_amount", 70)
                .containsEntry("mileage_restore_amount", 30)
                .containsEntry("closed_at", Timestamp.from(COMPLETED_AT.toInstant()))
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM charge_correction"))
                .containsEntry("status", "REFUNDED")
                .containsEntry("completed_at", Timestamp.from(COMPLETED_AT.toInstant()));
        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "PAID")
                .containsEntry("refunded_total", 100);
        assertThat(OutboxEvents.all(jdbc))
                .singleElement()
                .satisfies(alert -> assertThat(alert.payload()).isEqualTo(JSON.readTree("""
                        {"alertType":"BIL_DIFF_REFUND_COMPLETED","target":"USER","targetUserId":"U1",
                         "occurredAt":"2026-12-24T09:00:00+09:00","validUntil":"2026-12-25T09:00:00+09:00",
                         "priority":"NORMAL","causeId":"A1:2:1","businessId":"A1",
                         "params":{"rentalId":"A1","refundAmount":100,"cardCancelAmount":70,
                                   "mileageRestoreAmount":30}}""")));
        assertThat(fixture.count("ops_case")).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-BIL-19 2단계·D-BIL-60 탈퇴한 회원의 차액 환불이 완료되면 반영만 하고 알리지 않는다")
    void completesWithdrawnUser(boolean isMarked) {
        fixture.addDiffRefund("A1", "REQUESTED", 0, START);
        if (isMarked) {
            jdbc.sql("UPDATE rental_charge SET is_user_withdrawn = true").update();
        } else {
            fixture.addWithdrawalLock("U1", "W1", "CONFIRMED");
        }

        applyDiffRefundResult.execute(result(COMPLETED));

        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "REFUNDED");
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-19 3단계·D-BIL-54 실패가 확정되면 정정액을 유지하고 사유를 저장해 배정할 확인 건으로 남긴다")
    void fails() {
        fixture.addDiffRefund("A1", "REQUESTED", 0, START);

        applyDiffRefundResult.execute(result(FAILED));
        applyDiffRefundResult.execute(fromResponse(new Failed("REF-1", 100, "CANCEL_DECLINED", "ANOMALY")));

        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "FAILED")
                .containsEntry("fail_reason", "CANCEL_DECLINED")
                .containsEntry("decline_reason", "ANOMALY")
                .containsEntry("closed_at", Timestamp.from(START.toInstant()))
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "MANUAL");
        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("amount", 2_900)
                .containsEntry("refunded_total", 0);
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "DIFF_REFUND_FAILED")
                .containsEntry("handling", "ASSIGN")
                .containsEntry("target_type", "DIFF_REFUND")
                .containsEntry("target_id", "A1:2:1")
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", "U1")
                .containsEntry("status", "OPEN");
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-19 2단계·D-BIL-51 실패로 남긴 시도가 늦게 완료되면 완료로 바꾸고 확인 건을 시스템이 닫는다")
    void completesAfterFailure() {
        fixture.addDiffRefund("A1", "REQUESTED", 0, START);
        applyDiffRefundResult.execute(result(FAILED));

        applyDiffRefundResult.execute(result(COMPLETED));

        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("decline_reason", "ANOMALY");
        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "REFUNDED");
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("refunded_total", 100);
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("status", "CLOSED");
        assertThat(fixture.texts("SELECT action || '=' || actor_type FROM ops_case_history ORDER BY action"))
                .containsExactly("CLOSED=SYSTEM", "OPENED=SYSTEM");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(1);
    }

    static List<ApplyRefundResultCommand> mismatches() {
        return List.of(
                command("A1:2:1", "PAY-9", "ITEM-A1", "U1", "001", COMPLETED),
                command("A1:2:1", "PAY-A1", "ITEM-9", "U1", "001", COMPLETED),
                command("A1:2:1", "PAY-A1", "ITEM-A1", "U9", "001", COMPLETED),
                command("A1:2:1", "PAY-A1", "ITEM-A1", "U1", "002", COMPLETED),
                command("A1:2:1", "PAY-A1", "ITEM-A1", null, "002", FAILED),
                command("A1:2:1", "PAY-A1", "ITEM-A1", null, null, new Failed("REF-1", 90, "CANCEL_DECLINED", null)),
                result(new Completed("REF-1", 90, 60, 30, COMPLETED_AT)),
                result(new Completed("REF-1", 100, 60, 30, COMPLETED_AT)));
    }

    @ParameterizedTest
    @MethodSource("mismatches")
    @DisplayName("F-BIL-19 E1 결제, 항목, 회원, 지자체, 금액이 저장한 시도와 다르면 상태를 두고 한 번만 확인을 요청한다")
    void holdsMismatch(ApplyRefundResultCommand mismatch) {
        fixture.addDiffRefund("A1", "REQUESTED", 0, START);

        applyDiffRefundResult.execute(mismatch);
        applyDiffRefundResult.execute(mismatch);

        assertThat(fixture.row("SELECT * FROM diff_refund")).containsEntry("status", "REQUESTED");
        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "REFUND_WAIT");
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "RESULT_MISMATCH")
                .containsEntry("handling", "ASSIGN")
                .containsEntry("target_type", "DIFF_REFUND")
                .containsEntry("target_id", "A1:2:1")
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", "U1");
        assertThat(OutboxEvents.all(jdbc)).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_REFUND_RESULT_MISMATCH");
            assertThat(alert.payload().get("businessId").asString()).isEqualTo("A1:2:1");
            assertThat(alert.payload().get("params")).isEqualTo(JSON.readTree("""
                    {"caseType":"RESULT_MISMATCH","targetType":"DIFF_REFUND"}"""));
        });
    }

    @Test
    @DisplayName("F-BIL-19 E1 완료한 시도에 실패가 오면 완료를 유지하고 확인을 요청한다")
    void keepsCompleted() {
        fixture.addDiffRefund("A1", "REQUESTED", 0, START);
        applyDiffRefundResult.execute(result(COMPLETED));

        applyDiffRefundResult.execute(result(FAILED));

        assertThat(fixture.row("SELECT * FROM diff_refund")).containsEntry("status", "COMPLETED");
        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "REFUNDED");
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("case_type", "RESULT_MISMATCH");
    }

    @Test
    @DisplayName("F-BIL-19 E1 새 시도로 넘어간 정정에 앞 시도의 완료가 오면 반영하지 않고 확인을 요청한다")
    void holdsEarlierAttempt() {
        fixture.addDiffRefund("A1", "FAILED", 0, null);
        jdbc.sql("UPDATE charge_correction SET status = 'REFUND_WAIT', attempt_seq = 2")
                .update();

        applyDiffRefundResult.execute(result(COMPLETED));

        assertThat(fixture.row("SELECT * FROM diff_refund")).containsEntry("status", "FAILED");
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("refunded_total", 0);
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("case_type", "RESULT_MISMATCH");
    }

    @Test
    @DisplayName("F-BIL-19 E1 저장한 적이 없는 환불의 결과면 회원을 몰라도 확인할 건으로 남긴다")
    void holdsUnknown() {
        applyDiffRefundResult.execute(command("A9:2:1", "PAY-9", "ITEM-9", null, "001", FAILED));

        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "RESULT_MISMATCH")
                .containsEntry("target_id", "A9:2:1")
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", null);
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    /** 이벤트로 온 결과 */
    static ApplyRefundResultCommand result(Outcome outcome) {
        return command("A1:2:1", "PAY-A1", "ITEM-A1", "U1", "001", outcome);
    }

    /** 요청의 응답으로 온 결과. 회원과 지자체가 없다 */
    private static ApplyRefundResultCommand fromResponse(Outcome outcome) {
        return command("A1:2:1", "PAY-A1", "ITEM-A1", null, null, outcome);
    }

    private static ApplyRefundResultCommand command(
            String refundReasonId,
            String paymentId,
            String paymentItemId,
            @Nullable String userId,
            @Nullable String tenantId,
            Outcome outcome) {
        return ApplyRefundResultCommand.of(refundReasonId, paymentId, paymentItemId, userId, tenantId, outcome);
    }
}
