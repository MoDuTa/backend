package com.moduta.billing.application.charge;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.charge.ApplyChargeTest.charge;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.dto.ApplyChargeCommand.ApplyChargeCommandBuilder;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** 정정은 F-BIL-17이 받아 넘긴다. 도난 요금 30,000원이 청구된 대여 R1에서 시작한다. */
@BillingTest
class CorrectChargeTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final String CORRECTED = "SELECT * FROM charge_revision WHERE revision = 2";

    @Autowired
    ApplyCharge applyCharge;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void chargeTheft() {
        fixture.addPass("P1", "U1", "001");
        applyCharge.execute(charge("R1", 1, 30_000).endReason("THEFT_CONVERTED").build());
        jdbc.sql("DELETE FROM outbox_event").update();
    }

    @Test
    @DisplayName("F-BIL-12 2·4·5단계 납부 전이면 미납을 줄이고, 처리 결과를 답하고 시민에게 알린다")
    void reducesArrears() {
        applyCharge.execute(correction(2, 2_000).build());

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "UNPAID")
                .containsEntry("initial_amount", 30_000)
                .containsEntry("amount", 2_000)
                .containsEntry("refund_requested_total", 0);
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 1);
        assertThat(fixture.row("SELECT * FROM rental_charge"))
                .containsEntry("applied_revision", 2L)
                .containsEntry("amount", 2_000)
                .containsEntry("end_reason", "RETURNED");
        assertThat(fixture.row("SELECT * FROM charge_correction"))
                .containsEntry("status", "FIXED")
                .containsEntry("before_amount", 30_000)
                .containsEntry("after_amount", 2_000)
                .containsEntry("refund_amount", 0)
                .containsEntry("attempt_seq", 0);
        assertThat(fixture.count("diff_refund")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01"))
                .singleElement()
                .satisfies(answer -> assertThat(answer.payload()).isEqualTo(JSON.readTree("""
                        {"rentalId":"001-R1","revision":2,"userId":"U1","result":"APPLIED","amount":2000,
                         "processedAt":"2026-12-24T09:00:00+09:00"}""")));
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).singleElement().satisfies(alert -> {
            assertThat(alert.tenantId()).isEqualTo("001");
            assertThat(alert.payload()).isEqualTo(JSON.readTree("""
                    {"alertType":"BIL_CHARGE_CORRECTED","target":"USER","targetUserId":"U1",
                     "occurredAt":"2026-12-24T09:00:00+09:00","validUntil":"2026-12-25T09:00:00+09:00",
                     "priority":"NORMAL","causeId":"001-R1:2","businessId":"001-R1",
                     "params":{"rentalId":"001-R1","beforeAmount":30000,"afterAmount":2000,"refundAmount":0}}"""));
        });
    }

    @Test
    @DisplayName("F-BIL-12 2단계·R-BIL-01 납부 전에 0원이 되면 미납을 취소하고, 다른 미납이 없으면 대여 제한을 푼다")
    void cancelsArrears() {
        applyCharge.execute(correction(2, 0).build());

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "CANCELED")
                .containsEntry("amount", 0)
                .containsEntry("canceled_at", Timestamp.from(START.toInstant()));
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "FIXED");
        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "USED");
    }

    @Test
    @DisplayName("F-BIL-12 2단계·R-BIL-01 0원이 돼도 다른 미납이 있으면 대여 제한을 둔다")
    void keepsRestriction() {
        applyCharge.execute(charge("R2", 1, 3_000).build());

        applyCharge.execute(correction(2, 0).build());

        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 1);
        assertThat(fixture.texts("SELECT rental_id FROM arrears WHERE status = 'UNPAID'"))
                .containsExactly("001-R2");
    }

    @Test
    @DisplayName("F-BIL-12 3단계 납부 후면 납부 완료를 유지하고 줄어든 만큼의 환불 대기를 정정과 함께 저장한다")
    void requestsRefund() {
        pay();

        applyCharge.execute(correction(2, 2_000).build());

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "PAID")
                .containsEntry("amount", 2_000)
                .containsEntry("paid_amount", 30_000)
                .containsEntry("refund_requested_total", 28_000)
                .containsEntry("refunded_total", 0);
        assertThat(fixture.row("SELECT * FROM charge_correction"))
                .containsEntry("status", "REFUND_WAIT")
                .containsEntry("refund_amount", 28_000)
                .containsEntry("attempt_seq", 1);
        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("refund_reason_id", "001-R1:2:1")
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("payment_item_id", "ITEM-1")
                .containsEntry("tenant_id", "001")
                .containsEntry("amount", 28_000)
                .containsEntry("status", "WAITING")
                .containsEntry("requested_at", null)
                .containsEntry("next_check_at", Timestamp.from(START.toInstant()));
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .singleElement()
                .satisfies(alert -> assertThat(alert.payload()
                                .get("params")
                                .get("refundAmount")
                                .asInt())
                        .isEqualTo(28_000));
    }

    @ParameterizedTest
    @ValueSource(strings = {"REFUND_WAIT", "MANUAL"})
    @DisplayName("F-BIL-12 3단계·D-BIL-21 앞선 차액 환불이 끝나지 않았어도 다음 정정을 반영하고 그 차액을 따로 요청한다")
    void requestsEachRefund(String firstStatus) {
        pay();
        applyCharge.execute(correction(2, 20_000).endReason("THEFT_CONVERTED").build());
        jdbc.sql("UPDATE charge_correction SET status = ?").param(firstStatus).update();

        applyCharge.execute(correction(3, 0).build());

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "PAID")
                .containsEntry("amount", 0)
                .containsEntry("refund_requested_total", 30_000);
        assertThat(fixture.texts("SELECT refund_reason_id || '=' || amount FROM diff_refund ORDER BY revision"))
                .containsExactly("001-R1:2:1=10000", "001-R1:3:1=20000");
    }

    @Test
    @DisplayName("F-BIL-12 1단계 금액이 같은 정정은 차수만 기록하고 결과를 답하며, 시민에게 알리지 않는다")
    void recordsSameAmount() {
        applyCharge.execute(correction(2, 30_000).build());

        assertThat(fixture.row("SELECT * FROM rental_charge"))
                .containsEntry("applied_revision", 2L)
                .containsEntry("amount", 30_000);
        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "UNPAID")
                .containsEntry("amount", 30_000);
        assertThat(fixture.count("charge_correction")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-12 1단계 0원으로 확정돼 미납이 없는 대여의 0원 정정도 차수만 기록하고 결과를 답한다")
    void recordsZero() {
        applyCharge.execute(charge("R2", 1, 0).endReason("ADMIN_RETURN").build());

        applyCharge.execute(charge("R2", 2, 0).build());

        assertThat(fixture.row("SELECT * FROM rental_charge WHERE rental_id = '001-R2'"))
                .containsEntry("applied_revision", 2L);
        assertThat(fixture.count("charge_correction")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(2);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"false, ISSUED", "true, ISSUED", "false, REFUNDING", "true, REFUNDED"})
    @DisplayName("F-BIL-12 2단계 요금 없이 종료로 정정되면 납부 여부와 이용권의 상태에 관계없이 유효 사용에서 뺀다")
    void excludesNoCharge(boolean isPaid, String passStatus) {
        if (isPaid) {
            pay();
        }
        jdbc.sql("UPDATE pass SET status = :status, ended_at = CASE WHEN :status = 'REFUNDED' THEN issued_at END")
                .param("status", passStatus)
                .update();

        applyCharge.execute(correction(2, 0).isNoCharge(true).build());

        assertThat(fixture.row("SELECT * FROM rental_charge")).containsEntry("is_no_charge_end", true);
        assertThat(fixture.row("SELECT * FROM pass_usage"))
                .containsEntry("status", "INVALID")
                .containsEntry("is_confirm_held", false);
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", passStatus)
                .containsEntry("valid_use_count", 0)
                .containsEntry("expires_at", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"THEFT_REPORTED", "ADMIN_RETURN"})
    @DisplayName("F-BIL-12 1단계·D-BIL-17 앞 차수가 도난 신고나 관리자 반납 보정으로 끝난 대여도 정정한다")
    void correctsOtherReasons(String endReason) {
        applyCharge.execute(charge("R2", 1, 8_000).endReason(endReason).build());

        applyCharge.execute(charge("R2", 2, 3_000).build());

        assertThat(fixture.row("SELECT * FROM arrears WHERE rental_id = '001-R2'"))
                .containsEntry("amount", 3_000);
    }

    @ParameterizedTest
    @CsvSource({
        "THEFT_CONVERTED, 002, 2000, TENANT_MISMATCH",
        "RETURNED, 001, 2000, NOT_THEFT_CHARGE",
        "THEFT_CONVERTED, 001, 30001, AMOUNT_INCREASED"
    })
    @DisplayName("F-BIL-12 E2·D-BIL-70 반영할 수 없는 정정은 최종 거절해 답하고 ROOT에 한 번 알리며, 다시 오면 거절만 다시 답한다")
    void rejects(String savedEndReason, String tenantId, int amount, String rejectReason) {
        jdbc.sql("UPDATE rental_charge SET end_reason = ?")
                .param(savedEndReason)
                .update();
        jdbc.sql("UPDATE charge_revision SET end_reason = ?")
                .param(savedEndReason)
                .update();

        applyCharge.execute(correction(2, amount).tenantId(tenantId).build());
        applyCharge.execute(correction(2, amount).tenantId(tenantId).build());

        assertThat(fixture.row("SELECT * FROM rental_charge"))
                .containsEntry("applied_revision", 1L)
                .containsEntry("amount", 30_000);
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 30_000);
        assertThat(fixture.row(CORRECTED))
                .containsEntry("result", "REJECTED")
                .containsEntry("reject_reason", rejectReason)
                .containsEntry("tenant_id", tenantId);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(2).allSatisfy(answer -> {
            assertThat(answer.tenantId()).isEqualTo(tenantId);
            assertThat(answer.payload().get("result").asString()).isEqualTo("REJECTED");
            assertThat(answer.payload().get("rejectReason").asString()).isEqualTo(rejectReason);
        });
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "CORRECTION_REJECTED")
                .containsEntry("handling", "ROOT")
                .containsEntry("target_type", "CHARGE_REVISION")
                .containsEntry("target_id", "001-R1:2")
                .containsEntry("tenant_id", "001");
        assertThat(fixture.cases()).containsExactly("001-R1:2=CLOSED/09:00 OPENED:SYSTEM,CLOSED:SYSTEM");
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_CORRECTION_REJECTED");
            assertThat(alert.payload().get("businessId").asString()).isEqualTo("001-R1");
            assertThat(alert.payload().get("params"))
                    .isEqualTo(JSON.readTree("{\"rentalId\":\"001-R1\",\"revision\":2,\"rejectReason\":\"%s\"}"
                            .formatted(rejectReason)));
        });
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-12·D-BIL-60 회원 번호가 비어 온 정정은 저장한 회원으로 똑같이 처리하고 알리지 않는다")
    void correctsWithdrawnUser() {
        pay();

        applyCharge.execute(correction(2, 2_000).userId(null).build());

        assertThat(fixture.row("SELECT * FROM rental_charge")).containsEntry("is_user_withdrawn", true);
        assertThat(fixture.row("SELECT * FROM diff_refund")).containsEntry("amount", 28_000);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01"))
                .singleElement()
                .satisfies(answer ->
                        assertThat(answer.payload().get("userId").asString()).isEqualTo("U1"));
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"CONFIRMED, 0", "PROCESSING, 1", "CANCELED, 1"})
    @DisplayName("F-BIL-12 5단계·D-BIL-60 회원 번호가 있어도 탈퇴가 확정된 회원이면 알리지 않는다")
    void skipsAlertAfterWithdrawal(String lockStatus, int alerts) {
        fixture.addWithdrawalLock("U1", "W1", lockStatus);

        applyCharge.execute(correction(2, 2_000).build());

        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 2_000);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).hasSize(alerts);
    }

    @ParameterizedTest
    @ValueSource(ints = {2_000, 30_000})
    @DisplayName("F-BIL-12 E1 그 미납을 결제하는 중이면 금액이 같아도 보관하고, 청구를 바꾸지도 답하지도 않는다")
    void holds(int amount) {
        startPayment();

        applyCharge.execute(correction(2, amount).userId(null).build());
        applyCharge.execute(correction(2, amount).userId(null).build());

        assertThat(fixture.row(CORRECTED))
                .containsEntry("result", "HELD")
                .containsEntry("amount", amount)
                .containsEntry("processed_at", null);
        assertThat(fixture.row("SELECT * FROM rental_charge"))
                .containsEntry("applied_revision", 1L)
                .containsEntry("amount", 30_000)
                .containsEntry("is_user_withdrawn", true);
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 30_000);
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-12 E1 여러 번 보관하면 가장 큰 차수만 남기고, 늦게 온 작은 차수는 받은 것만 기록한다")
    void holdsLatest() {
        startPayment();

        applyCharge.execute(correction(2, 20_000).endReason("THEFT_CONVERTED").build());
        applyCharge.execute(correction(4, 2_000).build());
        applyCharge.execute(correction(3, 10_000).build());

        assertThat(fixture.texts("SELECT revision || '=' || result FROM charge_revision ORDER BY revision"))
                .containsExactly("1=APPLIED", "2=SUPERSEDED", "3=SUPERSEDED", "4=HELD");
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-12 E2 결제하는 중에 온 거절할 정정은 바로 거절하고, 앞서 보관한 정정은 그대로 둔다")
    void rejectsWhilePaying() {
        startPayment();
        applyCharge.execute(correction(2, 2_000).build());

        applyCharge.execute(correction(3, 40_000).build());

        assertThat(fixture.texts("SELECT revision || '=' || result FROM charge_revision ORDER BY revision"))
                .containsExactly("1=APPLIED", "2=HELD", "3=REJECTED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01"))
                .singleElement()
                .satisfies(answer ->
                        assertThat(answer.payload().get("revision").asInt()).isEqualTo(3));
    }

    @ParameterizedTest
    @CsvSource({"THEFT_CONVERTED, 8000, AMOUNT_INCREASED", "RETURNED, 1000, NOT_THEFT_CHARGE"})
    @DisplayName("F-BIL-12 1단계·E2 결제하는 중이면 보관한 정정을 앞 차수로 보고 거절하며, 비교한 값을 남기고 ROOT에 알린다")
    void rejectsAgainstHeld(String heldEndReason, int amount, String rejectReason) {
        startPayment();
        applyCharge.execute(correction(2, 2_000).endReason(heldEndReason).build());

        applyCharge.execute(correction(3, amount).build());

        assertThat(fixture.texts("SELECT revision || '=' || result FROM charge_revision ORDER BY revision"))
                .containsExactly("1=APPLIED", "2=HELD", "3=REJECTED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).singleElement().satisfies(answer -> {
            assertThat(answer.payload().get("revision").asInt()).isEqualTo(3);
            assertThat(answer.payload().get("rejectReason").asString()).isEqualTo(rejectReason);
        });
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
        assertThat(JSON.readTree(fixture.texts("SELECT detail::text FROM ops_case")
                                .getFirst())
                        .get("saved"))
                .isEqualTo(JSON.readTree(
                        "{\"revision\":2,\"amount\":2000,\"endReason\":\"%s\"}".formatted(heldEndReason)));
    }

    /** 자전거를 찾아 반납으로 끝난 대여 R1의 정정 */
    static ApplyChargeCommandBuilder correction(long revision, int amount) {
        return charge("R1", revision, amount).correctionCause("THEFT_RECOVERED");
    }

    private void pay() {
        jdbc.sql("""
                UPDATE arrears SET status = 'PAID', paid_amount = amount, payment_id = 'PAY-1', payment_item_id = 'ITEM-1',
                       paid_at = :now
                """).param("now", START).update();
        jdbc.sql("UPDATE member SET unpaid_count = 0").update();
    }

    private void startPayment() {
        fixture.addArrearsPayment(
                "Q1",
                "U1",
                "001",
                "PAY-1",
                false,
                fixture.texts("SELECT arrears_id FROM arrears").getFirst());
    }
}
