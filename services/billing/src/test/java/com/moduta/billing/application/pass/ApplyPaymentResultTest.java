package com.moduta.billing.application.pass;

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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

@BillingTest
class ApplyPaymentResultTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final OffsetDateTime PAID_AT = START.minusSeconds(3);

    @Autowired
    ApplyPaymentResult applyPaymentResult;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-BIL-18 1단계 결제에 성공하면 주문을 완료하고 주문에 저장한 조건으로 이용권을 한 장 발급한다")
    void issuesPass() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
        // 주문한 뒤 상품이 바뀌어도 주문할 때의 조건을 쓴다
        fixture.addPolicy("001", 13, 99_000, true);

        applyPaymentResult.execute(succeeded("O1"));
        applyPaymentResult.execute(succeeded("O1"));

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("paid_at", Timestamp.from(PAID_AT.toInstant()))
                .containsEntry("closed_at", Timestamp.from(START.toInstant()))
                .containsEntry("next_check_at", null);
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("user_id", "U1")
                .containsEntry("tenant_id", "001")
                .containsEntry("issue_type", "PURCHASE")
                .containsEntry("order_id", "O1")
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("payment_item_id", "ITEM-1")
                .containsEntry("product_name", "30일권")
                .containsEntry("price", 30_000)
                .containsEntry("ride_minutes", 60)
                .containsEntry("valid_days", 30)
                .containsEntry("refund_window_days", 7)
                .containsEntry("partial_refund", "PRORATED")
                .containsEntry("paid_at", Timestamp.from(PAID_AT.toInstant()))
                .containsEntry("issued_at", Timestamp.from(START.toInstant()))
                .containsEntry("started_at", null)
                .containsEntry("expires_at", null)
                .containsEntry("valid_use_count", 0)
                .containsEntry("status", "ISSUED");
        // 바로 결과를 본 결제는 알리지 않는다
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("F-BIL-18 1단계 결제 번호를 받기 전에 온 성공이면 그 번호를 주문의 결제로 저장하고 발급한다")
    void issuesBeforePaymentIdIsSaved() {
        fixture.addPendingOrder("O1", "U1", "001", null, false);

        applyPaymentResult.execute(succeeded("O1"));

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("payment_id", "PAY-1");
        assertThat(fixture.count("pass")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "CANCELED", "EXPIRED"})
    @DisplayName("F-BIL-18 3단계 결제가 실패·취소·만료로 끝나면 주문을 취소하고 이용권을 발급하지 않는다")
    void cancelsOrder(String status) {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);

        applyPaymentResult.execute(closed("O1", status));
        applyPaymentResult.execute(closed("O1", status));

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "CANCELED")
                .containsEntry("cancel_reason", "PAYMENT_NOT_COMPLETED")
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("closed_at", Timestamp.from(START.toInstant()))
                .containsEntry("next_check_at", null);
        assertThat(fixture.count("pass")).isZero();
        assertThat(fixture.count("ops_case")).isZero();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-18 5단계·EV-BIL-03 확인 중으로 안내한 결제의 성공은 발급하면서 결제 번호당 한 번 알린다")
    void alertsGuidedSuccess() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", true);

        applyPaymentResult.execute(succeeded("O1"));
        applyPaymentResult.execute(succeeded("O1"));

        List<OutboxEvents.Saved> alerts = OutboxEvents.ofType(jdbc, "EV-BIL-03");
        assertThat(alerts).hasSize(1);
        OutboxEvents.Saved alert = alerts.getFirst();
        assertThat(alert.topic()).isEqualTo("central.billing.alert-requested");
        assertThat(alert.messageKey()).isEqualTo("U1");
        assertThat(alert.tenantId()).isEqualTo("001");
        String passId = fixture.texts("SELECT pass_id FROM pass").getFirst();
        assertThat(alert.payload()).isEqualTo(JSON.readTree("""
                {"alertType":"BIL_PAYMENT_SUCCEEDED","target":"USER","targetUserId":"U1",
                 "occurredAt":"2026-12-24T09:00:00+09:00","validUntil":"2026-12-25T09:00:00+09:00",
                 "priority":"NORMAL","causeId":"PAY-1","businessId":"PAY-1",
                 "params":{"sourceType":"PASS_PURCHASE","passId":"%s"}}""".formatted(passId)));
    }

    @Test
    @DisplayName("F-BIL-18 5단계·D-BIL-47 확인 중으로 안내한 결제의 실패와 만료는 알리고, 시민이 직접 취소한 것은 알리지 않는다")
    void alertsGuidedFailure() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", true);
        fixture.addPendingOrder("O2", "U2", "001", "PAY-2", true);
        fixture.addPendingOrder("O3", "U3", "001", "PAY-3", true);

        applyPaymentResult.execute(closed("O1", "FAILED"));
        applyPaymentResult.execute(result("PAY-2", "O2", "U2", "001", "CANCELED", item("PASS", "O2", 30_000)));
        applyPaymentResult.execute(result("PAY-3", "O3", "U3", "001", "EXPIRED", item("PASS", "O3", 30_000)));

        List<OutboxEvents.Saved> alerts = OutboxEvents.all(jdbc);
        assertThat(alerts)
                .extracting(alert -> alert.payload().get("alertType").asString())
                .containsOnly("BIL_PAYMENT_FAILED");
        assertThat(alerts)
                .extracting(alert -> alert.payload().get("causeId").asString())
                .containsExactly("PAY-1", "PAY-3");
        assertThat(alerts)
                .extracting(alert -> alert.payload().get("params").toString())
                .containsOnly("{\"sourceType\":\"PASS_PURCHASE\"}");
        assertThat(fixture.texts("SELECT DISTINCT status FROM purchase_order")).containsExactly("CANCELED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PAUSED", "ENDED"})
    @DisplayName("F-BIL-18 1단계·D-BIL-20 운영 중지·종료가 적용된 지자체의 이용권을 발급하면 그 회원에게 안내를 한 번 보낸다")
    void alertsStoppedTenant(String status) {
        fixture.addTenant("001", status);
        addNoticeJob("001", status);
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);

        applyPaymentResult.execute(succeeded("O1"));

        List<OutboxEvents.Saved> alerts = OutboxEvents.all(jdbc);
        assertThat(alerts).hasSize(1);
        assertThat(alerts.getFirst().payload().get("alertType").asString()).isEqualTo("BIL_TENANT_" + status);
        assertThat(alerts.getFirst().payload().get("priority").asString()).isEqualTo("BULK");
        assertThat(alerts.getFirst().payload().get("validUntil").asString()).isEqualTo("2026-12-27T09:00:00+09:00");
        assertThat(alerts.getFirst().payload().get("causeId").asString()).isEqualTo("001:3:U1");
        assertThat(alerts.getFirst().payload().get("params").get("tenantName").asString())
                .isEqualTo("가람시");
        assertThat(fixture.row("SELECT * FROM closure_notice_sent"))
                .containsEntry("tenant_id", "001")
                .containsEntry("applied_no", 3L)
                .containsEntry("user_id", "U1");
    }

    @Test
    @DisplayName("F-BIL-18 1단계·D-BIL-20 이미 안내받은 회원이거나 적용 시각만 지난 예정이면 안내하지 않는다")
    void skipsNotice() {
        fixture.addTenant("001", "PAUSED");
        addNoticeJob("001", "PAUSED");
        jdbc.sql(
                        "INSERT INTO closure_notice_sent (tenant_id, applied_no, user_id, requested_by) VALUES ('001', 3, 'U1', 'JOB')")
                .update();
        fixture.addTenant("002", "ACTIVE");
        fixture.schedule("002", "PAUSED", START.minusHours(1));
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
        fixture.addPendingOrder("O2", "U1", "002", "PAY-2", false);

        applyPaymentResult.execute(succeeded("O1"));
        applyPaymentResult.execute(result("PAY-2", "O2", "U1", "002", "SUCCEEDED", item("PASS", "O2", 30_000)));

        assertThat(fixture.count("pass")).isEqualTo(2);
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-18 E1 취소된 주문에 성공이 오면 발급하지 않고 확인할 건으로 남기며 ROOT에 한 번 알린다")
    void holdsLateSuccess() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
        applyPaymentResult.execute(closed("O1", "EXPIRED"));

        applyPaymentResult.execute(succeeded("O1"));
        applyPaymentResult.execute(succeeded("O1"));

        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("status", "CANCELED");
        assertThat(fixture.count("pass")).isZero();
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "LATE_SUCCESS")
                .containsEntry("handling", "ASSIGN")
                .containsEntry("target_type", "ORDER")
                .containsEntry("target_id", "O1")
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", "U1")
                .containsEntry("status", "OPEN");
        List<OutboxEvents.Saved> alerts = OutboxEvents.all(jdbc);
        assertThat(alerts).hasSize(1);
        OutboxEvents.Saved alert = alerts.getFirst();
        String caseId = fixture.texts("SELECT case_id FROM ops_case").getFirst();
        assertThat(alert.eventType()).isEqualTo("EV-COM-01");
        assertThat(alert.topic()).isEqualTo("central.billing.ops-alert-requested");
        assertThat(alert.messageKey()).isEqualTo(caseId);
        assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_PAYMENT_RESULT_MISMATCH");
        assertThat(alert.payload().get("target").asString()).isEqualTo("ROOT");
        assertThat(alert.payload().get("priority").asString()).isEqualTo("URGENT");
        assertThat(alert.payload().get("validUntil").asString()).isEqualTo("2026-12-25T09:00:00+09:00");
        assertThat(alert.payload().get("causeId").asString()).isEqualTo(caseId);
        assertThat(alert.payload().get("businessId").asString()).isEqualTo("O1");
        assertThat(alert.payload().toString()).doesNotContain("U1", "30000");
    }

    @Test
    @DisplayName("F-BIL-18 E1 결제 생성이 거절돼 결제 번호 없이 취소한 주문에 성공이 와도 발급하지 않고 확인할 건으로 남긴다")
    void holdsSuccessAfterRejection() {
        fixture.addPendingOrder("O1", "U1", "001", null, false);
        jdbc.sql(
                        "UPDATE purchase_order SET status = 'CANCELED', cancel_reason = 'PAYMENT_CREATE_REJECTED', closed_at = ?")
                .param(START)
                .update();

        applyPaymentResult.execute(succeeded("O1"));

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "CANCELED")
                .containsEntry("payment_id", null);
        assertThat(fixture.count("pass")).isZero();
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("case_type", "LATE_SUCCESS");
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    static Stream<ApplyPaymentResultCommand> mismatches() {
        return Stream.of(
                result("PAY-9", "O1", "U1", "001", "SUCCEEDED", item("PASS", "O1", 30_000)),
                result("PAY-1", "O1", "U9", "001", "SUCCEEDED", item("PASS", "O1", 30_000)),
                result("PAY-1", "O1", "U1", "002", "SUCCEEDED", item("PASS", "O1", 30_000)),
                result("PAY-1", "O1", "U1", "001", "SUCCEEDED", item("PASS", "O1", 29_999)),
                result("PAY-1", "O1", "U1", "001", "SUCCEEDED", item("PASS", "O9", 30_000)),
                result("PAY-1", "O1", "U1", "001", "SUCCEEDED", item("ARREARS", "O1", 30_000)),
                result("PAY-1", "O1", "U1", "001", "SUCCEEDED"),
                result("PAY-1", "O1", "U1", "001", "SUCCEEDED", item("PASS", "O1", 30_000), item("PASS", "O1", 30_000)),
                result("PAY-9", "O1", "U1", "001", "FAILED", item("PASS", "O1", 30_000)));
    }

    @ParameterizedTest
    @MethodSource("mismatches")
    @DisplayName("F-BIL-18 E1 결제 번호·회원·지자체·항목·금액이 다르면 주문을 그대로 두고, 맞는 결과가 오면 그때 발급한다")
    void holdsMismatch(ApplyPaymentResultCommand mismatch) {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", true);

        applyPaymentResult.execute(mismatch);
        applyPaymentResult.execute(mismatch);

        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("status", "PENDING");
        assertThat(fixture.count("pass")).isZero();
        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "RESULT_MISMATCH")
                .containsEntry("tenant_id", "001")
                .containsEntry("user_id", "U1");
        assertThat(fixture.texts("SELECT detail->'saved'->>'paymentId' FROM ops_case"))
                .containsExactly("PAY-1");
        assertThat(fixture.texts("SELECT detail->'received'->>'paymentId' FROM ops_case"))
                .containsExactly(mismatch.getPaymentId());
        assertThat(OutboxEvents.all(jdbc))
                .extracting(OutboxEvents.Saved::eventType)
                .containsExactly("EV-COM-01");

        applyPaymentResult.execute(succeeded("O1"));
        assertThat(fixture.count("pass")).isOne();
    }

    @Test
    @DisplayName("F-BIL-18 E1 이미 발급한 주문에 실패가 오면 이용권을 그대로 두고 확인할 건으로 남긴다")
    void keepsCompletedOrder() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
        applyPaymentResult.execute(succeeded("O1"));

        applyPaymentResult.execute(closed("O1", "FAILED"));

        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("status", "COMPLETED");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", "ISSUED");
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("case_type", "RESULT_MISMATCH");
    }

    @Test
    @DisplayName("F-BIL-18 E1 저장한 적이 없는 주문의 결과면 확인할 건으로만 남긴다")
    void holdsUnknownOrder() {
        applyPaymentResult.execute(succeeded("O1"));

        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "RESULT_MISMATCH")
                .containsEntry("target_id", "O1");
        assertThat(fixture.count("pass")).isZero();
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).hasSize(1);
    }

    static ApplyPaymentResultCommand succeeded(String orderId) {
        return closed(orderId, "SUCCEEDED");
    }

    static ApplyPaymentResultCommand succeeded(String orderId, int amount) {
        return result("PAY-1", orderId, "U1", "001", "SUCCEEDED", item("PASS", orderId, amount));
    }

    /** 회원 U1이 지자체 001에서 산 30일권의 결제 PAY-1이 끝난 결과 */
    static ApplyPaymentResultCommand closed(String orderId, String status) {
        return result("PAY-1", orderId, "U1", "001", status, item("PASS", orderId, 30_000));
    }

    private static ApplyPaymentResultCommand result(
            String paymentId, String orderId, String userId, String tenantId, String status, Item... items) {
        return ApplyPaymentResultCommand.of(paymentId, orderId, userId, tenantId, status, PAID_AT, List.of(items));
    }

    private static Item item(String itemType, String sourceItemId, int amount) {
        return new Item("ITEM-1", itemType, sourceItemId, amount);
    }

    private void addNoticeJob(String tenantId, String status) {
        jdbc.sql("INSERT INTO closure_notice_job (tenant_id, applied_no, notice_status) VALUES (?, 3, ?)")
                .param(tenantId)
                .param(status)
                .update();
    }
}
