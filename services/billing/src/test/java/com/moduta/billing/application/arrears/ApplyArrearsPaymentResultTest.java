package com.moduta.billing.application.arrears;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand.Item;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 회원 U1의 미납은 001의 A1(3,000원)·A2(2,000원)·A3(500원)이고, 요청 Q1은 A1과 A2를 담았다. */
@BillingTest
class ApplyArrearsPaymentResultTest {

    private static final OffsetDateTime PAID_AT = START.minusSeconds(3);

    @Autowired
    ApplyArrearsPaymentResult applyArrearsPaymentResult;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addArrears() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addArrears("A2", "U1", "001", 2_000);
        fixture.addArrears("A3", "U1", "001", 500);
    }

    @Test
    @DisplayName("F-BIL-18 2단계 결제에 담긴 미납만 납부 완료로 바꾸고, 남은 미납이 있으면 대여 제한을 둔다")
    void paysTargetsOnly() {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", false, "A1", "A2");

        applyArrearsPaymentResult.execute(succeeded());
        applyArrearsPaymentResult.execute(succeeded());

        assertThat(fixture.row("SELECT * FROM arrears_payment"))
                .containsEntry("status", "APPLIED")
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("end_reason", null)
                .containsEntry("closed_at", at(START))
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM arrears WHERE arrears_id = 'A1'"))
                .containsEntry("status", "PAID")
                .containsEntry("amount", 3_000)
                .containsEntry("paid_amount", 3_000)
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("payment_item_id", "ITEM-A1")
                .containsEntry("paid_at", at(PAID_AT))
                .containsEntry("active_request_id", null);
        assertThat(fixture.texts("SELECT arrears_id FROM arrears WHERE status = 'UNPAID'"))
                .containsExactly("A3");
        assertThat(fixture.texts("SELECT payment_item_id FROM arrears_payment_item ORDER BY item_seq"))
                .containsExactly("ITEM-A1", "ITEM-A2");
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 1);
        assertThat(fixture.count("ops_case")).isZero();
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-18 2단계·R-BIL-01 마지막 미납까지 내면 전국 대여 제한이 풀린다")
    void liftsRestriction() {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", false, "A1", "A2", "A3");

        applyArrearsPaymentResult.execute(
                result("PAY-1", "U1", "001", "SUCCEEDED", item("A3", 500), item("A1", 3_000), item("A2", 2_000)));

        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "CANCELED", "EXPIRED"})
    @DisplayName("F-BIL-18 3단계 결제가 성립하지 않으면 요청만 끝내고, 미납은 그대로 두어 다시 낼 수 있다")
    void endsPayment(String status) {
        fixture.addArrearsPayment("Q1", "U1", "001", null, false, "A1", "A2");

        applyArrearsPaymentResult.execute(closed(status));

        assertThat(fixture.row("SELECT * FROM arrears_payment"))
                .containsEntry("status", "ENDED")
                .containsEntry("end_reason", "PAYMENT_NOT_COMPLETED")
                .containsEntry("payment_id", "PAY-1");
        assertThat(fixture.texts(
                        "SELECT arrears_id FROM arrears WHERE status = 'UNPAID' AND active_request_id IS NULL"))
                .hasSize(3);
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 3);
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIL-18 5단계 확인 중으로 안내했던 납부가 성공하면 반영한 뒤 결제마다 한 번 알린다")
    void alertsSuccess() {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", true, "A1", "A2");

        applyArrearsPaymentResult.execute(succeeded());
        applyArrearsPaymentResult.execute(succeeded());

        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_PAYMENT_SUCCEEDED");
            assertThat(alert.payload().get("causeId").asString()).isEqualTo("PAY-1");
            assertThat(alert.payload().get("params").get("sourceType").asString())
                    .isEqualTo("ARREARS_PAYMENT");
            assertThat(alert.payload().get("params").get("paidArrearsCount").asInt())
                    .isEqualTo(2);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "CANCELED", "EXPIRED"})
    @DisplayName("F-BIL-18 5단계·D-BIL-47 확인 중으로 안내했던 납부의 실패와 만료는 알리고, 직접 취소는 알리지 않는다")
    void alertsGuidedFailure(String status) {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", true, "A1", "A2");

        applyArrearsPaymentResult.execute(closed(status));

        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03"))
                .extracting(alert -> alert.payload().get("alertType").asString())
                .isEqualTo(status.equals("CANCELED") ? List.of() : List.of("BIL_PAYMENT_FAILED"));
    }

    @Test
    @DisplayName("F-BIL-18 E1 이미 끝난 요청에 성공이 오면 미납을 바꾸지 않고 담당자가 확인할 건을 한 번 남긴다")
    void holdsLateSuccess() {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", false, "A1", "A2");
        applyArrearsPaymentResult.execute(closed("EXPIRED"));

        applyArrearsPaymentResult.execute(succeeded());
        applyArrearsPaymentResult.execute(succeeded());

        assertThat(fixture.row("SELECT * FROM arrears_payment")).containsEntry("status", "ENDED");
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 3);
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "LATE_SUCCESS")
                .containsEntry("handling", "ASSIGN")
                .containsEntry("target_type", "ARREARS_PAYMENT")
                .containsEntry("target_id", "Q1")
                .containsEntry("user_id", "U1");
        assertThat(fixture.row("SELECT * FROM ops_case_history"))
                .containsEntry("case_id", fixture.row("SELECT * FROM ops_case").get("case_id"))
                .containsEntry("action", "OPENED")
                .containsEntry("actor_type", "SYSTEM")
                .containsEntry("occurred_at", at(START));
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_PAYMENT_RESULT_MISMATCH");
            assertThat(alert.payload().get("businessId").asString()).isEqualTo("Q1");
            assertThat(alert.payload().get("params").get("targetType").asString())
                    .isEqualTo("ARREARS_PAYMENT");
        });
    }

    @Test
    @DisplayName("F-BIL-18 E1 이미 납부로 반영한 요청에 실패가 오면 납부를 되돌리지 않고 확인할 건으로 남긴다")
    void holdsFailureAfterPaid() {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", false, "A1", "A2");
        applyArrearsPaymentResult.execute(succeeded());

        applyArrearsPaymentResult.execute(closed("FAILED"));

        assertThat(fixture.row("SELECT * FROM arrears_payment")).containsEntry("status", "APPLIED");
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 1);
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("case_type", "RESULT_MISMATCH");
    }

    static Stream<ApplyPaymentResultCommand> mismatches() {
        return Stream.of(
                result("PAY-2", "U1", "001", "SUCCEEDED", item("A1", 3_000), item("A2", 2_000)),
                result("PAY-1", "U2", "001", "SUCCEEDED", item("A1", 3_000), item("A2", 2_000)),
                result("PAY-1", "U1", "002", "SUCCEEDED", item("A1", 3_000), item("A2", 2_000)),
                result("PAY-1", "U1", "001", "SUCCEEDED", item("A1", 3_000)),
                result("PAY-1", "U1", "001", "SUCCEEDED", item("A1", 3_000), item("A1", 3_000)),
                result("PAY-1", "U1", "001", "SUCCEEDED", item("A1", 3_000), item("A3", 2_000)),
                result("PAY-1", "U1", "001", "SUCCEEDED", item("A1", 2_000), item("A2", 3_000)),
                result("PAY-1", "U1", "001", "SUCCEEDED", item("A1", 3_000), new Item("ITEM-A2", "PASS", "A2", 2_000)),
                result("PAY-1", "U1", "001", "FAILED", item("A1", 3_000), item("A2", 1_000)));
    }

    @ParameterizedTest
    @MethodSource("mismatches")
    @DisplayName("F-BIL-18 E1·R-BIL-06 결제 번호, 회원, 지자체, 항목, 금액 가운데 하나라도 다르면 반영하지 않고 확인할 건으로 남긴다")
    void holdsMismatch(ApplyPaymentResultCommand result) {
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-1", true, "A1", "A2");

        applyArrearsPaymentResult.execute(result);

        assertThat(fixture.row("SELECT * FROM arrears_payment")).containsEntry("status", "CHECKING");
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 3);
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "RESULT_MISMATCH")
                .containsEntry("tenant_id", "001");
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-03")).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-18 E1 저장한 적이 없는 요청의 결과면 확인할 건으로만 남긴다")
    void holdsUnknown() {
        applyArrearsPaymentResult.execute(succeeded());

        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "RESULT_MISMATCH")
                .containsEntry("target_type", "ARREARS_PAYMENT")
                .containsEntry("target_id", "Q1");
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 3);
    }

    /** 요청 Q1의 결제 PAY-1이 성공한 결과 */
    static ApplyPaymentResultCommand succeeded() {
        return closed("SUCCEEDED");
    }

    static ApplyPaymentResultCommand closed(String status) {
        return result("PAY-1", "U1", "001", status, item("A1", 3_000), item("A2", 2_000));
    }

    private static ApplyPaymentResultCommand result(
            String paymentId, String userId, String tenantId, String status, Item... items) {
        return ApplyPaymentResultCommand.of(paymentId, "Q1", userId, tenantId, status, PAID_AT, List.of(items));
    }

    private static Item item(String arrearsId, int amount) {
        return new Item("ITEM-" + arrearsId, "ARREARS", arrearsId, amount);
    }

    private static Timestamp at(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
