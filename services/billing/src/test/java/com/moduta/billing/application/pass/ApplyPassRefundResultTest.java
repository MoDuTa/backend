package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.pass.PassRefundResults.COMPLETED_AT;
import static com.moduta.billing.application.pass.PassRefundResults.completed;
import static com.moduta.billing.application.pass.PassRefundResults.failed;
import static com.moduta.billing.application.pass.PassRefundResults.failedByEvent;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.ApplyCharge;
import com.moduta.billing.application.charge.dto.ApplyChargeCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Outcome;
import com.moduta.billing.application.pass.dto.ConfirmPassUsageCommand;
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

/** 회원 U1이 이용권 P1의 3만 원 전액 환불을 신청한 시도 RF1의 결과 */
@BillingTest
class ApplyPassRefundResultTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    ApplyPassRefundResult applyPassRefundResult;

    @Autowired
    ConfirmPassUsage confirmPassUsage;

    @Autowired
    ApplyCharge applyCharge;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void requestRefund() {
        fixture.addPaidPass("P1", "U1", "001", null);
        fixture.addCheckingRefund("RF1", "P1", 0, START.plusMinutes(1));
    }

    @Test
    @DisplayName("F-BIL-19 1·4단계 완료되면 이용권을 환불로 끝내고 알림함에 알리며, 다시 와도 한 번만 반영한다")
    void completes() {
        applyPassRefundResult.execute(completed("RF1", "P1", 30_000));
        applyPassRefundResult.execute(completed("RF1", "P1", 30_000));

        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("payment_refund_id", "REF-P1")
                .containsEntry("card_cancel_amount", 27_000)
                .containsEntry("mileage_restore_amount", 3_000)
                .containsEntry("closed_at", at(COMPLETED_AT))
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", "REFUNDED")
                .containsEntry("ended_at", at(COMPLETED_AT));
        assertThat(OutboxEvents.all(jdbc))
                .singleElement()
                .satisfies(alert -> assertThat(alert.payload()).isEqualTo(JSON.readTree("""
                        {"alertType":"BIL_PASS_REFUND_COMPLETED","target":"USER","targetUserId":"U1",
                         "occurredAt":"2026-12-24T09:00:00+09:00","validUntil":"2026-12-25T09:00:00+09:00",
                         "priority":"NORMAL","causeId":"RF1","businessId":"P1",
                         "params":{"passId":"P1","amount":30000,"cardCancelAmount":27000,
                                   "mileageRestoreAmount":3000}}""")));
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("F-BIL-19 3·4단계 확인 중으로 안내한 뒤 거절되면 이용권을 발급 상태로 돌리고 한 번만 알린다")
    void rejectsGuided() {
        jdbc.sql("UPDATE pass_refund SET is_processing_guided = true").update();

        applyPassRefundResult.execute(failed("RF1", "P1"));
        applyPassRefundResult.execute(failed("RF1", "P1"));

        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("status", "REJECTED")
                .containsEntry("payment_refund_id", "REF-P1")
                .containsEntry("fail_reason", "CANCEL_DECLINED")
                .containsEntry("closed_at", at(START))
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", "ISSUED")
                .containsEntry("ended_at", null);
        assertThat(OutboxEvents.all(jdbc))
                .singleElement()
                .satisfies(alert -> assertThat(alert.payload()).isEqualTo(JSON.readTree("""
                        {"alertType":"BIL_PASS_REFUND_FAILED","target":"USER","targetUserId":"U1",
                         "occurredAt":"2026-12-24T09:00:00+09:00","validUntil":"2026-12-25T09:00:00+09:00",
                         "priority":"NORMAL","causeId":"RF1","businessId":"P1",
                         "params":{"passId":"P1","failReason":"CANCEL_DECLINED"}}""")));
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("F-BIL-19 4단계·D-BIL-67 신청이 응답하지 못하고 멈춰 안내한 적이 없어도 이벤트로 온 거절은 한 번 알린다")
    void alertsRejectionByEvent() {
        applyPassRefundResult.execute(failedByEvent("RF1", "P1"));
        applyPassRefundResult.execute(failedByEvent("RF1", "P1"));

        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("status", "REJECTED")
                .containsEntry("is_processing_guided", false);
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "ISSUED");
        assertThat(OutboxEvents.all(jdbc)).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_PASS_REFUND_FAILED");
            assertThat(alert.payload().get("causeId").asString()).isEqualTo("RF1");
        });
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("F-BIL-19 4단계·D-BIL-47 확인 중으로 안내하지 않았고 요청의 응답으로 확정된 즉시 거절은 알리지 않는다")
    void doesNotAlertImmediateRejection() {
        applyPassRefundResult.execute(failed("RF1", "P1"));

        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "ISSUED");
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-19 3단계·F-BIL-16 E2 거절되면 환불 중에 보관한 대여를 유효 사용으로 되살려 가장 이른 시작 시각부터 유효기간을 센다")
    void revivesHeldRides() {
        confirmRide("RQ2", START.plusHours(1));
        confirmRide("RQ1", START.minusMinutes(5));

        applyPassRefundResult.execute(failed("RF1", "P1"));

        assertThat(fixture.texts("SELECT status || '/' || is_confirm_held FROM pass_usage"))
                .containsExactly("USED/false", "USED/false");
        assertThat(fixture.row("SELECT * FROM pass_usage WHERE rent_request_id = '001-RQ1'"))
                .containsEntry("closed_at", at(START));
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", "ISSUED")
                .containsEntry("valid_use_count", 2)
                .containsEntry("started_at", at(START.minusMinutes(5)))
                .containsEntry("expires_at", at(START.minusMinutes(5).plusDays(30)));
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("F-BIL-19 1단계·F-BIL-16 E2 완료되면 보관한 대여를 되살리지 않고 대여마다 이상 건으로 남긴다")
    void recordsHeldRides() {
        confirmRide("RQ1", START);
        confirmRide("RQ2", START.plusHours(1));

        applyPassRefundResult.execute(completed("RF1", "P1", 30_000));
        applyPassRefundResult.execute(completed("RF1", "P1", 30_000));

        assertThat(fixture.texts("SELECT status || '/' || is_confirm_held FROM pass_usage"))
                .containsExactly("RELEASED/false", "RELEASED/false");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", "REFUNDED")
                .containsEntry("valid_use_count", 0)
                .containsEntry("started_at", null);
        assertThat(fixture.texts("SELECT case_type || '=' || target_id FROM ops_case ORDER BY target_id"))
                .containsExactly("REFUNDED_PASS_RIDE=001-RQ1", "REFUNDED_PASS_RIDE=001-RQ2");
        assertThat(fixture.cases()).allMatch(saved -> saved.endsWith(" OPENED:SYSTEM,CLOSED:SYSTEM"));
        assertThat(JSON.readTree(fixture.texts("SELECT detail FROM ops_case ORDER BY target_id")
                        .getFirst()))
                .isEqualTo(JSON.readTree("""
                        {"rentalId":"001-RQ1","passId":"P1","startedAt":"2026-12-24T00:00Z"}"""));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-BIL-19 1·3단계 보관한 대여가 그사이 요금 없이 끝나 무효가 됐으면 결과가 무엇이든 무효를 유지한다")
    void keepsInvalidRide(boolean isCompleted) {
        confirmRide("RQ1", START);
        applyCharge.execute(ApplyChargeCommand.builder()
                .tenantId("001")
                .rentalId("001-RQ1")
                .rentRequestId("001-RQ1")
                .userId("U1")
                .passId("P1")
                .revision(1)
                .amount(0)
                .endReason("ADMIN_RETURN")
                .startedAt(START)
                .isNoCharge(true)
                .build());

        applyPassRefundResult.execute(isCompleted ? completed("RF1", "P1", 30_000) : failed("RF1", "P1"));

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "INVALID");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("valid_use_count", 0)
                .containsEntry("started_at", null);
        assertThat(fixture.count("ops_case")).isZero();
    }

    static List<ApplyRefundResultCommand> mismatches() {
        Completed completed = new Completed("REF-P1", 30_000, 27_000, 3_000, COMPLETED_AT);
        return List.of(
                command("PAY-9", "ITEM-P1", "U1", "001", completed),
                command("PAY-P1", "ITEM-9", "U1", "001", completed),
                command("PAY-P1", "ITEM-P1", "U9", "001", completed),
                command("PAY-P1", "ITEM-P1", "U1", "002", completed),
                command("PAY-P1", "ITEM-P1", null, "002", new Failed("REF-P1", null, "CANCEL_DECLINED", null)),
                command("PAY-P1", "ITEM-P1", null, null, new Failed("REF-P1", 29_000, "CANCEL_DECLINED", null)),
                command("PAY-P1", "ITEM-P1", null, null, new Completed("REF-P1", 29_000, 26_000, 3_000, COMPLETED_AT)),
                command("PAY-P1", "ITEM-P1", null, null, new Completed("REF-P1", 30_000, 26_000, 3_000, COMPLETED_AT)));
    }

    @ParameterizedTest
    @MethodSource("mismatches")
    @DisplayName("F-BIL-19 E1 결제, 항목, 회원, 지자체, 금액이 저장한 시도와 다르면 상태를 두고 한 번만 확인을 요청한다")
    void holdsMismatch(ApplyRefundResultCommand mismatch) {
        applyPassRefundResult.execute(mismatch);
        applyPassRefundResult.execute(mismatch);

        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("status", "CHECKING")
                .containsEntry("next_check_at", at(START.plusMinutes(1)));
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "REFUNDING");
        assertMismatchCase();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-BIL-19 E1·D-BIL-67 이미 끝난 환불에 반대 결과가 오면 이용권과 환불을 바꾸지 않고 한 번만 확인을 요청한다")
    void holdsOppositeResult(boolean isCompletedFirst) {
        ApplyRefundResultCommand first = isCompletedFirst ? completed("RF1", "P1", 30_000) : failed("RF1", "P1");
        ApplyRefundResultCommand opposite = isCompletedFirst ? failed("RF1", "P1") : completed("RF1", "P1", 30_000);
        applyPassRefundResult.execute(first);
        int alerts = OutboxEvents.ofType(jdbc, "EV-BIL-03").size();

        applyPassRefundResult.execute(opposite);
        applyPassRefundResult.execute(opposite);

        assertThat(fixture.row("SELECT * FROM pass_refund"))
                .containsEntry("status", isCompletedFirst ? "COMPLETED" : "REJECTED");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", isCompletedFirst ? "REFUNDED" : "ISSUED");
        assertMismatchCase();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(alerts);
    }

    @Test
    @DisplayName("F-BIL-19 E1 앞 시도가 거절된 뒤 새로 신청한 환불은 앞 시도의 늦은 완료로 끝나지 않는다")
    void doesNotCompleteNextAttempt() {
        applyPassRefundResult.execute(failed("RF1", "P1"));
        fixture.addCheckingRefund("RF2", "P1", 0, START.plusMinutes(1));

        applyPassRefundResult.execute(completed("RF1", "P1", 30_000));

        assertThat(fixture.texts("SELECT refund_attempt_id || '=' || status FROM pass_refund ORDER BY 1"))
                .containsExactly("RF1=REJECTED", "RF2=CHECKING");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "REFUNDING");
        assertMismatchCase();
    }

    @Test
    @DisplayName("F-BIL-19 E1 저장한 적이 없는 시도의 결과는 이용권을 바꾸지 않고 확인할 건으로 남긴다")
    void holdsUnknownAttempt() {
        applyPassRefundResult.execute(completed("RF9", "P1", 30_000));

        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "REFUNDING");
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "RESULT_MISMATCH")
                .containsEntry("target_id", "RF9")
                .containsEntry("user_id", null);
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    private void assertMismatchCase() {
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "RESULT_MISMATCH")
                .containsEntry("handling", "ASSIGN")
                .containsEntry("target_type", "PASS_REFUND")
                .containsEntry("target_id", "RF1")
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", "U1");
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_REFUND_RESULT_MISMATCH");
            assertThat(alert.payload().get("businessId").asString()).isEqualTo("RF1");
            assertThat(alert.payload().get("params")).isEqualTo(JSON.readTree("""
                    {"caseType":"RESULT_MISMATCH","targetType":"PASS_REFUND"}"""));
        });
    }

    private void confirmRide(String request, OffsetDateTime startedAt) {
        confirmPassUsage.execute(ConfirmPassUsageCommand.builder()
                .tenantId("001")
                .rentalId("001-" + request)
                .rentRequestId("001-" + request)
                .userId("U1")
                .passId("P1")
                .startedAt(startedAt)
                .build());
    }

    private static ApplyRefundResultCommand command(
            String paymentId,
            String paymentItemId,
            @Nullable String userId,
            @Nullable String tenantId,
            Outcome outcome) {
        return ApplyRefundResultCommand.of("RF1", paymentId, paymentItemId, userId, tenantId, outcome);
    }

    private static Timestamp at(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
