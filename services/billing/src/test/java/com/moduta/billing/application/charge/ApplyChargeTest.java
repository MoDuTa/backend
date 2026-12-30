package com.moduta.billing.application.charge;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.dto.ApplyChargeCommand;
import com.moduta.billing.application.pass.ApplyPaymentResult;
import com.moduta.billing.application.pass.CheckPurchaseEligibility;
import com.moduta.billing.application.pass.CheckRentalEligibility;
import com.moduta.billing.application.pass.ConfirmPassUsage;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.pass.dto.ConfirmPassUsageCommand;
import com.moduta.billing.domain.UnprocessableEventException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

@BillingTest
class ApplyChargeTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    ApplyCharge applyCharge;

    @Autowired
    ConfirmPassUsage confirmPassUsage;

    @Autowired
    ApplyPaymentResult applyPaymentResult;

    @Autowired
    CheckRentalEligibility rentalEligibility;

    @Autowired
    CheckPurchaseEligibility purchaseEligibility;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addPass() {
        fixture.addPass("P1", "U1", "001");
    }

    @Test
    @DisplayName("F-BIL-17 1·4단계 요금이 0원보다 크면 미납 하나를 등록해 전국 대여를 제한하고 처리 결과를 알린다")
    void registersArrears() {
        applyCharge.execute(charge("R1", 1, 3_000).build());

        assertThat(fixture.row("SELECT * FROM rental_charge"))
                .containsEntry("rental_id", "001-R1")
                .containsEntry("user_id", "U1")
                .containsEntry("tenant_id", "001")
                .containsEntry("applied_revision", 1L)
                .containsEntry("amount", 3_000)
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("is_no_charge_end", false)
                .containsEntry("is_user_withdrawn", false)
                .containsEntry("first_applied_at", Timestamp.from(START.toInstant()));
        assertThat(fixture.row("SELECT * FROM charge_revision"))
                .containsEntry("revision", 1L)
                .containsEntry("result", "APPLIED")
                .containsEntry("processed_at", Timestamp.from(START.toInstant()));
        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("rental_id", "001-R1")
                .containsEntry("user_id", "U1")
                .containsEntry("tenant_id", "001")
                .containsEntry("reason", "RETURNED")
                .containsEntry("initial_amount", 3_000)
                .containsEntry("amount", 3_000)
                .containsEntry("status", "UNPAID")
                .containsEntry("occurred_at", Timestamp.from(START.toInstant()));
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).singleElement().satisfies(event -> {
            assertThat(event.topic()).isEqualTo("central.billing.charge-processed");
            assertThat(event.messageKey()).isEqualTo("001-R1");
            assertThat(event.tenantId()).isEqualTo("001");
            assertThat(event.payload()).isEqualTo(JSON.readTree("""
                    {"rentalId":"001-R1","revision":1,"userId":"U1","result":"APPLIED","amount":3000,
                     "processedAt":"2026-12-24T09:00:00+09:00"}"""));
        });
    }

    @Test
    @DisplayName("F-BIL-17 1단계 0원이면 미납과 대여 제한 없이 확정만 저장하고 처리 결과를 알린다")
    void appliesZero() {
        applyCharge.execute(charge("R1", 1, 0).build());

        assertThat(fixture.row("SELECT * FROM rental_charge")).containsEntry("amount", 0);
        assertThat(fixture.count("arrears")).isZero();
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "USED");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"REFUNDING", "REFUNDED"})
    @DisplayName("F-BIL-16 E2·F-BIL-17 1단계 환불 중이거나 환불된 이용권으로 한 대여도 초과 요금은 평소처럼 청구한다")
    void chargesAfterRefund(String passStatus) {
        jdbc.sql("UPDATE pass SET status = :status, ended_at = CASE WHEN :status = 'REFUNDED' THEN issued_at END")
                .param("status", passStatus)
                .update();

        applyCharge.execute(charge("R1", 1, 3_000).build());

        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 3_000);
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 1);
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", passStatus)
                .containsEntry("valid_use_count", 0);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-17 2단계 요금 없이 끝난 대여는 이용권 사용에서 빼고, 유효 대여가 없으면 사용 전으로 돌린다")
    void excludesNoCharge() {
        confirm("R1");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("valid_use_count", 1);

        applyCharge.execute(charge("R1", 1, 0).isNoCharge(true).build());

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "INVALID");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("valid_use_count", 0)
                .containsEntry("started_at", null)
                .containsEntry("expires_at", null);
        assertThat(fixture.row("SELECT * FROM rental_charge")).containsEntry("is_no_charge_end", true);
    }

    @Test
    @DisplayName("F-BIL-17 2단계·D-BIL-01 만료된 뒤 새 이용권을 샀어도 요금 없이 끝나면 사용 전으로 돌리고, 쓰던 새 이용권 다음에 쓴다")
    void restoresBesideNewPass() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPolicy("001", 12, 30_000, true);
        confirm("R1");
        clock.advance(Duration.ofHours(25));
        fixture.addPass("P2", "U1", "001", "ISSUED", START.plusHours(48), START.plusHours(24));

        applyCharge.execute(charge("R1", 1, 0).isNoCharge(true).build());

        assertThat(fixture.row("SELECT * FROM pass WHERE pass_id = 'P1'"))
                .containsEntry("status", "ISSUED")
                .containsEntry("valid_use_count", 0)
                .containsEntry("expires_at", null);
        assertThat(rentalEligibility.execute("U1", "001").getPassId()).isEqualTo("P2");
        assertThat(purchaseBlockReasons()).containsExactly("PASS_OWNED");
        clock.advance(Duration.ofHours(24));
        assertThat(rentalEligibility.execute("U1", "001").getPassId()).isEqualTo("P1");
        assertThat(purchaseBlockReasons()).containsExactly("PASS_OWNED");
    }

    @Test
    @DisplayName("F-BIL-17 2단계·D-BIL-01 만료된 뒤 새 이용권을 결제하는 중에 요금 없이 끝나도, 결제에 성공하면 두 장을 모두 쓴다")
    void restoresBesidePendingOrder() {
        confirm("R1");
        clock.advance(Duration.ofHours(25));
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);

        applyCharge.execute(charge("R1", 1, 0).isNoCharge(true).build());
        applyPaymentResult.execute(ApplyPaymentResultCommand.of(
                "PAY-1",
                "O1",
                "U1",
                "001",
                "SUCCEEDED",
                START.plusHours(25),
                List.of(new ApplyPaymentResultCommand.Item("ITEM-1", "PASS", "O1", 30_000))));

        assertThat(fixture.row("SELECT count(*) AS held FROM pass WHERE status = 'ISSUED' AND expires_at IS NULL"))
                .containsEntry("held", 2L);
        assertThat(rentalEligibility.execute("U1", "001").getPassId()).isEqualTo("P1");
    }

    @Test
    @DisplayName("F-BIL-17 2단계 요금 없이 끝난 확정이 대여 확정보다 먼저 와도 이용권을 쓴 것으로 세지 않는다")
    void excludesNoChargeBeforeConfirm() {
        applyCharge.execute(charge("R1", 1, 0).isNoCharge(true).build());
        confirm("R1");

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "INVALID");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("valid_use_count", 0);
    }

    @Test
    @DisplayName("F-BIL-17 3단계·D-BIL-28 대여 확정을 받지 못했으면 요금 확정의 시작 시각으로 유효기간을 시작한다")
    void fillsMissingConfirm() {
        applyCharge.execute(
                charge("R1", 1, 3_000).startedAt(START.minusHours(2)).build());
        confirm("R1");

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "USED");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("valid_use_count", 1)
                .containsEntry("started_at", Timestamp.from(START.minusHours(2).toInstant()))
                .containsEntry("expires_at", Timestamp.from(START.plusHours(22).toInstant()));
    }

    @Test
    @DisplayName("F-BIL-17 E1 같은 확정이나 더 작은 차수가 다시 오면 요금은 두고 가장 최근에 반영한 결과만 다시 알린다")
    void answersAgain() {
        applyCharge.execute(charge("R1", 2, 3_000).build());
        clock.advance(Duration.ofHours(1));

        applyCharge.execute(charge("R1", 2, 3_000).build());
        applyCharge.execute(charge("R1", 1, 9_000).build());

        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 3_000);
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 1);
        assertThat(fixture.count("charge_revision")).isOne();
        List<OutboxEvents.Saved> answers = OutboxEvents.ofType(jdbc, "EV-BIL-01");
        assertThat(answers).hasSize(3);
        assertThat(answers)
                .extracting(answer -> answer.payload().toString())
                .containsOnly(answers.getFirst().payload().toString());
    }

    @ParameterizedTest
    @CsvSource({"4000, RETURNED", "3000, ADMIN_RETURN"})
    @DisplayName("F-BIL-17 E1 같은 차수의 금액이나 종료 사유가 다르면 바꾸지 않고 ROOT에 한 번 알리며, 반영했다고 답하지 않는다")
    void reportsConflict(int amount, String endReason) {
        applyCharge.execute(charge("R1", 1, 3_000).build());

        applyCharge.execute(charge("R1", 1, amount).endReason(endReason).build());
        applyCharge.execute(charge("R1", 1, amount).endReason(endReason).build());

        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 3_000);
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "CHARGE_CONFLICT")
                .containsEntry("handling", "ROOT")
                .containsEntry("target_type", "CHARGE_REVISION")
                .containsEntry("target_id", "001-R1:1");
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_CHARGE_CONFLICT");
            assertThat(alert.payload().get("businessId").asString()).isEqualTo("001-R1");
            assertThat(alert.payload().get("params")).isEqualTo(JSON.readTree("""
                    {"rentalId":"001-R1","revision":1}"""));
        });
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-17 E1 최종 거절한 차수가 다시 오면 거절한 결과를 알리고, 보관 중인 차수면 알리지 않는다")
    void answersStoredResult() {
        applyCharge.execute(charge("R1", 1, 3_000).build());
        addRevision(2, 5_000, "REJECTED", "AMOUNT_INCREASED");
        addRevision(3, 1_000, "HELD", null);

        applyCharge.execute(charge("R1", 2, 5_000).build());
        applyCharge.execute(charge("R1", 3, 1_000).build());

        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(2).last().satisfies(answer -> {
            assertThat(answer.payload().get("revision").asInt()).isEqualTo(2);
            assertThat(answer.payload().get("result").asString()).isEqualTo("REJECTED");
            assertThat(answer.payload().get("rejectReason").asString()).isEqualTo("AMOUNT_INCREASED");
        });
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 3_000);
    }

    @Test
    @DisplayName("F-BIL-17 이미 반영한 대여의 새 정정은 F-BIL-12가 생길 때까지 반영하지 않고 실패로 남긴다")
    void refusesCorrection() {
        applyCharge.execute(charge("R1", 1, 3_000).build());

        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> applyCharge.execute(charge("R1", 2, 1_000)
                        .correctionCause("THEFT_RECOVERED")
                        .userId(null)
                        .build()));

        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("amount", 3_000);
        assertThat(fixture.row("SELECT * FROM rental_charge")).containsEntry("is_user_withdrawn", false);
        assertThat(fixture.count("charge_revision")).isOne();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-17·D-BIL-60 회원 번호가 비어 온 첫 확정은 이용권의 회원에게 청구하고 탈퇴한 회원의 대여로 표시한다")
    void chargesWithdrawnUser() {
        applyCharge.execute(charge("R1", 1, 3_000).userId(null).build());

        assertThat(fixture.row("SELECT * FROM rental_charge"))
                .containsEntry("user_id", "U1")
                .containsEntry("is_user_withdrawn", true);
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("user_id", "U1");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01"))
                .singleElement()
                .satisfies(answer ->
                        assertThat(answer.payload().get("userId").asString()).isEqualTo("U1"));
    }

    @Test
    @DisplayName("F-BIL-17·D-BIL-60 회원 번호가 비어 다시 오면 저장한 회원으로 답하고, 표시는 되돌리지 않는다")
    void marksWithdrawnUserLater() {
        applyCharge.execute(charge("R1", 1, 3_000).build());

        applyCharge.execute(charge("R1", 1, 3_000).userId(null).build());
        applyCharge.execute(charge("R1", 1, 3_000).build());

        assertThat(fixture.row("SELECT * FROM rental_charge")).containsEntry("is_user_withdrawn", true);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(3);
    }

    @Test
    @DisplayName("F-BIL-17 번호, 이용권, 회원, 지자체가 저장한 것과 어긋난 확정은 처음이든 다시 온 것이든 반영하지 않는다")
    void refusesMismatch() {
        applyCharge.execute(charge("R1", 1, 3_000).build());

        for (ApplyChargeCommand command : List.of(
                charge("R2", 1, 3_000).tenantId("002").build(),
                charge("R2", 1, 3_000).rentRequestId("002-R2").build(),
                charge("R2", 1, 3_000).passId("P9").build(),
                charge("R2", 1, 3_000).userId("U2").build(),
                charge("R1", 1, 3_000).userId("U2").build(),
                charge("R1", 1, 3_000).tenantId("002").build())) {
            assertThatExceptionOfType(UnprocessableEventException.class).isThrownBy(() -> applyCharge.execute(command));
        }

        assertThat(fixture.count("rental_charge")).isOne();
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(1);
    }

    /** 회원 U1이 이용권 P1로 {@code START}부터 탄 대여의 확정 */
    static ApplyChargeCommand.ApplyChargeCommandBuilder charge(String rental, long revision, int amount) {
        return ApplyChargeCommand.builder()
                .tenantId("001")
                .rentalId("001-" + rental)
                .rentRequestId("001-" + rental)
                .userId("U1")
                .passId("P1")
                .revision(revision)
                .amount(amount)
                .endReason("RETURNED")
                .startedAt(START);
    }

    private List<String> purchaseBlockReasons() {
        return purchaseEligibility.execute("U1", "001", "PASS_30D").getBlockReasons();
    }

    private void confirm(String rental) {
        confirmPassUsage.execute(ConfirmPassUsageCommand.builder()
                .tenantId("001")
                .rentalId("001-" + rental)
                .rentRequestId("001-" + rental)
                .userId("U1")
                .passId("P1")
                .startedAt(START)
                .build());
    }

    private void addRevision(long revision, int amount, String result, @Nullable String reason) {
        jdbc.sql("""
                INSERT INTO charge_revision
                    (rental_id, revision, tenant_id, amount, end_reason, correction_cause, result, reject_reason,
                     received_at, processed_at)
                VALUES ('001-R1', :revision, '001', :amount, 'RETURNED', 'THEFT_RECOVERED', :result, :reason, :now,
                        CASE WHEN :result = 'REJECTED' THEN CAST(:now AS timestamptz) END)
                """)
                .param("revision", revision)
                .param("amount", amount)
                .param("result", result)
                .param("reason", reason, Types.VARCHAR)
                .param("now", START)
                .update();
    }
}
