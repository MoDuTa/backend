package com.moduta.settlement.application.closing;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static com.moduta.settlement.SettlementTestConfig.refund;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.refund.ReflectRefund;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import com.moduta.settlement.fake.FakePayment;
import java.sql.Date;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SettlementTest
class ConfirmMonthlySettlementsTest {

    private static final LocalDate NOVEMBER = LocalDate.of(2026, 11, 1);
    private static final OffsetDateTime PAID_IN_NOVEMBER = OffsetDateTime.parse("2026-11-20T10:00:00+09:00");

    /** payment의 건수가 정수 범위를 넘으면 그날의 기록을 저장하지 못한다. */
    private static final MonthlyTotals UNSAVABLE = new MonthlyTotals(3_000_000_000L, 0, 0, 0, 0, 0, 0, 0);

    @Autowired
    ConfirmMonthlySettlements confirm;

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    ReflectRefund reflectRefund;

    @Autowired
    FakePayment payment;

    @Autowired
    SettlementFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void atTwoOnFirstDay() {
        moveTo("2027-01-01T02:00:00+09:00");
    }

    @Test
    @DisplayName("F-SET-03 4단계 건수와 합계가 payment와 같으면 순금액을 저장하고 확정한다")
    void closesEqualMonth() {
        bothHave(payment("PAY-1", "ITEM-1"));
        bothHave(refund("REF-1", "PAY-1", "ITEM-1").build());

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("net_card_amount", 1_400L)
                .containsEntry("net_mileage_amount", 600L)
                .containsEntry("settlement_amount", 2_000L)
                .containsEntry("hold_reason", null)
                .extractingByKeys("closed_at", "last_compared_at")
                .doesNotContainNull();
        assertThat(result("001"))
                .containsEntry("outcome", "CLOSED")
                .containsEntry("run_date", Date.valueOf("2027-01-01"))
                .containsEntry("compare_count", 1)
                .containsEntry("pay_collect_count", 1)
                .containsEntry("pay_collect_amount", 3_000L)
                .containsEntry("pay_refund_card_amount", 700L)
                .containsEntry("filled_collect_count", 0)
                .containsEntry("filled_refund_count", 0);
        assertThat(payment.countCalls("collections 001")).isZero();
    }

    @Test
    @DisplayName("F-SET-03 3단계 빠진 수납과 환불만 채우고 한 번 더 비교해 확정한다")
    void fillsMissing() {
        bothHave(payment("PAY-1", "ITEM-1"));
        payment.hasPaid(payment("PAY-2", item("ITEM-2", 1_000, 1_000, 0), item("ITEM-3", 2_000, 0, 2_000))
                .build());
        payment.hasPaid(payment("PAY-3", "ITEM-4"));
        payment.hasRefunded(refund("REF-1", "PAY-1", "ITEM-1").build());
        payment.hasRefunded(refund("REF-2", "PAY-3", "ITEM-4").build());
        payment.hasRefunded(refund("REF-3", "PAY-3", "ITEM-4").build());

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("collect_count", 4)
                .containsEntry("refund_count", 3)
                .containsEntry("settlement_amount", 6_000L);
        assertThat(jdbc.sql("SELECT payment_item_id FROM collection_item WHERE source = 'RECON' ORDER BY 1")
                        .query(String.class)
                        .list())
                .containsExactly("ITEM-2", "ITEM-3", "ITEM-4");
        assertThat(result("001"))
                .containsEntry("outcome", "CLOSED")
                .containsEntry("compare_count", 1)
                .containsEntry("filled_collect_count", 3)
                .containsEntry("filled_refund_count", 3);
    }

    @Test
    @DisplayName("F-SET-03 1단계 이벤트를 하나도 받지 못한 지자체도 payment 목록에서 찾아 확정한다")
    void findsTenantFromPayment() {
        payment.hasPaid(payment("PAY-1", item("ITEM-1", 1_000, 1_000, 0))
                .tenantId("015")
                .build());

        confirm.execute();

        assertThat(fixture.month("015", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("settlement_amount", 1_000L);
    }

    @Test
    @DisplayName("F-SET-03 1단계 거래가 없던 달에는 월 정산을 만들지 않고, 진행 중인 달은 비교하지 않는다")
    void skipsEmptyAndCurrentMonth() {
        bothHave(payment("PAY-1", item("ITEM-1", 1_000, 1_000, 0))
                .closedAt(OffsetDateTime.parse("2027-01-01T00:00:00+09:00"))
                .build());

        confirm.execute();

        assertThat(jdbc.sql("SELECT status FROM monthly_settlement")
                        .query(String.class)
                        .list())
                .containsExactly("OPEN");
        assertThat(payment.calls()).containsExactly("tenants 2026-11-01", "tenants 2026-12-01");
    }

    @Test
    @DisplayName("D-SET-10 확정하지 못한 달을 이른 달부터 비교해, 앞 달에 채운 수납의 환불까지 같은 날 확정한다")
    void closesOldestFirst() {
        bothHave(payment("PAY-9", item("ITEM-9", 1_000, 1_000, 0))
                .closedAt(PAID_IN_NOVEMBER)
                .build());
        fixture.holdMonth("001", NOVEMBER);
        payment.hasPaid(payment("PAY-1", item("ITEM-1", 3_000, 2_100, 900))
                .closedAt(PAID_IN_NOVEMBER)
                .build());
        bothHave(refund("REF-1", "PAY-1", "ITEM-1").build());
        assertThat(fixture.month("001", DECEMBER)).containsEntry("pending_refund_count", 1);

        confirm.execute();

        assertThat(fixture.month("001", NOVEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("settlement_amount", 4_000L);
        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("settlement_amount", -1_000L);
        assertThat(fixture.count("pending_refund")).isZero();
    }

    @Test
    @DisplayName("F-SET-03 5단계 채운 뒤에도 다르면 이미 있는 값을 고치지 않고 다른 합계와 항목을 남겨 보류한다")
    void holdsMismatch() {
        collect(payment("PAY-1", "ITEM-1"));
        payment.hasPaid(payment("PAY-1", item("ITEM-1", 3_000, 3_000, 0)).build());
        collect(payment("PAY-2", "ITEM-2"));
        refundOf(refund("REF-1", "PAY-2", "ITEM-2").build());

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "HOLD")
                .containsEntry("hold_reason", "MISMATCH")
                .containsEntry("collect_card_amount", 4_200L)
                .containsEntry("settlement_amount", null)
                .extractingByKeys("hold_started_at", "last_compared_at")
                .doesNotContainNull();
        assertThat(holdDetail("001")).isEqualTo(new JsonMapper().readTree("""
                        {"differences":[
                           {"field":"collectCount","settlementValue":"2","paymentValue":"1"},
                           {"field":"collectAmount","settlementValue":"6000","paymentValue":"3000"},
                           {"field":"collectCardAmount","settlementValue":"4200","paymentValue":"3000"},
                           {"field":"collectMileageAmount","settlementValue":"1800","paymentValue":"0"},
                           {"field":"refundCount","settlementValue":"1","paymentValue":"0"},
                           {"field":"refundAmount","settlementValue":"1000","paymentValue":"0"},
                           {"field":"refundCardAmount","settlementValue":"700","paymentValue":"0"},
                           {"field":"refundMileageAmount","settlementValue":"300","paymentValue":"0"}],
                         "items":[
                           {"targetType":"COLLECTION","targetId":"ITEM-1","paymentItemId":"ITEM-1","amount":3000,
                            "occurredAt":"2026-12-01T10:01:12+09:00","kind":"VALUE_DIFFERENT"},
                           {"targetType":"COLLECTION","targetId":"ITEM-2","paymentItemId":"ITEM-2","amount":3000,
                            "occurredAt":"2026-12-01T10:01:12+09:00","kind":"NOT_IN_PAYMENT"},
                           {"targetType":"REFUND","targetId":"REF-1","paymentItemId":"ITEM-2","amount":1000,
                            "occurredAt":"2026-12-05T09:00:03+09:00","kind":"NOT_IN_PAYMENT"}],
                         "isTruncated":false}
                        """));
        assertThat(result("001")).containsEntry("outcome", "HOLD").containsEntry("hold_reason", "MISMATCH");
    }

    @Test
    @DisplayName("D-SET-20 확인할 항목이 100개를 넘으면 100개만 담고 잘렸다고 표시한다")
    void truncatesDetail() {
        ReflectCollectionCommand.Item[] items = IntStream.rangeClosed(1, 101)
                .mapToObj(number -> item("ITEM-%03d".formatted(number), 100, 100, 0))
                .toArray(ReflectCollectionCommand.Item[]::new);
        collect(payment("PAY-1", items).build());

        confirm.execute();

        JsonNode detail = holdDetail("001");
        assertThat(detail.get("items").size()).isEqualTo(100);
        assertThat(detail.get("isTruncated").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("D-SET-23 원 수납을 찾지 못한 대기 환불만 남으면 대기 환불을 까닭으로 보류하고, 수납이 들어온 다음 날 확정한다")
    void holdsPendingRefund() {
        bothHave(payment("PAY-1", "ITEM-1"));
        bothHave(refund("REF-1", "PAY-2", "ITEM-2").build());

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "HOLD")
                .containsEntry("hold_reason", "PENDING_REFUND");
        Object heldAt = fixture.month("001", DECEMBER).get("hold_started_at");

        moveTo("2027-01-02T02:00:00+09:00");
        bothHave(payment("PAY-2", "ITEM-2"));
        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("hold_reason", null)
                .containsEntry("hold_detail", null)
                .containsEntry("hold_started_at", heldAt);
        assertThat(fixture.count("reconciliation_result")).isEqualTo(2);
    }

    @Test
    @DisplayName("D-SET-23 대기 환불을 더해도 합계가 다르면 불일치를 까닭으로 보류한다")
    void holdsMismatchWithPending() {
        collect(payment("PAY-1", "ITEM-1"));
        bothHave(refund("REF-1", "PAY-2", "ITEM-2").build());

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).containsEntry("hold_reason", "MISMATCH");
    }

    @Test
    @DisplayName("F-SET-03 3단계 수납이 있는데도 대기로 남은 환불을 꺼내 반영한다")
    void releasesWaitingRefund() {
        bothHave(payment("PAY-1", "ITEM-1"));
        payment.hasRefunded(refund("REF-1", "PAY-1", "ITEM-1").build());
        jdbc.sql("""
                UPDATE monthly_settlement SET pending_refund_count = 1, revision = revision + 1;
                INSERT INTO pending_refund (refund_id, payment_item_id, payment_id, tenant_id, settlement_month,
                    item_type, completed_at, amount, card_cancel_amount, mileage_restore_amount, source)
                VALUES ('REF-1', 'ITEM-1', 'PAY-1', '001', '2026-12-01', 'PASS', '2026-12-05T09:00:03+09:00', 1000,
                    700, 300, 'EVENT')
                """).update();

        confirm.execute();

        assertThat(fixture.count("pending_refund")).isZero();
        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("settlement_amount", 2_000L);
        assertThat(result("001")).containsEntry("filled_refund_count", 0);
    }

    @Test
    @DisplayName("F-SET-03 E1 payment가 답하지 않은 지자체만 세 번 더 부른 뒤 보류하고 다른 지자체는 확정한다")
    void holdsUnanswered() {
        bothHave(payment("PAY-1", "ITEM-1"));
        bothHave(paymentOf("002", "PAY-2", "ITEM-2"));
        payment.fails("totals 002", 4);

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
        assertThat(fixture.month("002", DECEMBER))
                .containsEntry("status", "HOLD")
                .containsEntry("hold_reason", "NO_RESPONSE")
                .containsEntry("hold_detail", null)
                .containsEntry("last_compared_at", null);
        assertThat(result("002"))
                .containsEntry("outcome", "HOLD")
                .containsEntry("hold_reason", "NO_RESPONSE")
                .containsEntry("compare_count", 4)
                .containsEntry("pay_collect_count", null);
        assertThat(payment.countCalls("totals 002")).isEqualTo(4);
        assertThat(payment.countCalls("totals 001")).isEqualTo(1);
    }

    @Test
    @DisplayName("F-SET-03 E1 항목 목록을 받다가 끊겨도 채운 것은 두고, 다시 불러 이어서 확정한다")
    void continuesAfterBrokenList() {
        payment.hasPaid(payment("PAY-1", "ITEM-1"));
        payment.hasPaid(payment("PAY-2", "ITEM-2"));
        payment.hasRefunded(refund("REF-1", "PAY-1", "ITEM-1").build());
        payment.fails("refunds 001", 2);

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("collect_count", 2)
                .containsEntry("refund_count", 1);
        assertThat(result("001"))
                .containsEntry("compare_count", 3)
                .containsEntry("filled_collect_count", 2)
                .containsEntry("filled_refund_count", 1);
    }

    @Test
    @DisplayName("D-SET-22 한 결제의 항목이 두 묶음에 나뉘면 다음 묶음을 받을 때까지 하나도 반영하지 않는다")
    void keepsPaymentWhole() {
        OffsetDateTime time = OffsetDateTime.parse("2026-12-10T09:00:00+09:00");
        payment.hasPaid(payment("PAY-1", "ITEM-1"));
        payment.hasPaid(payment("PAY-2", item("ITEM-2", 1_000, 1_000, 0), item("ITEM-4", 2_000, 0, 2_000))
                .closedAt(time)
                .build());
        payment.hasPaid(payment("PAY-3", item("ITEM-3", 3_000, 2_100, 900))
                .closedAt(time)
                .build());
        payment.hasPaid(payment("PAY-4", item("ITEM-5", 3_000, 2_100, 900))
                .closedAt(time.plusSeconds(1))
                .build());
        payment.fails("collections 001 2", 4);

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("hold_reason", "NO_RESPONSE")
                .containsEntry("collect_count", 1);

        moveTo("2027-01-02T02:00:00+09:00");
        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("collect_count", 5);
        assertThat(jdbc.sql("SELECT count(DISTINCT xmin::text) FROM collection_item WHERE payment_id = 'PAY-2'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("F-SET-03 E1 항목 목록을 끝내 받지 못하면 채운 것은 두고 무응답으로 보류한다")
    void holdsAfterBrokenList() {
        payment.hasPaid(payment("PAY-1", "ITEM-1"));
        payment.hasRefunded(refund("REF-1", "PAY-1", "ITEM-1").build());
        payment.fails("refunds 001", 4);

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "HOLD")
                .containsEntry("hold_reason", "NO_RESPONSE")
                .containsEntry("collect_count", 1)
                .containsEntry("refund_count", 0);
        assertThat(result("001")).containsEntry("compare_count", 4).containsEntry("filled_collect_count", 1);
    }

    @Test
    @DisplayName("F-SET-03 E1 지자체 목록을 다시 불러 받으면 그대로 이어서 확정한다")
    void continuesAfterTenantList() {
        bothHave(payment("PAY-1", "ITEM-1"));
        payment.fails("tenants 2026-12-01", 1);

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
        assertThat(payment.countCalls("tenants 2026-12-01")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-SET-03 E1 지자체 목록을 끝내 받지 못하면 그 달의 확정하지 못한 지자체를 모두 보류한다")
    void holdsWithoutTenantList() {
        bothHave(payment("PAY-1", "ITEM-1"));
        bothHave(paymentOf("002", "PAY-2", "ITEM-2"));
        fixture.closeMonth("003", DECEMBER);
        payment.fails("tenants 2026-12-01", 4);

        confirm.execute();

        assertThat(jdbc.sql("SELECT tenant_id || ' ' || status || ' ' || COALESCE(hold_reason, '-')"
                                + " FROM monthly_settlement ORDER BY 1")
                        .query(String.class)
                        .list())
                .containsExactly("001 HOLD NO_TENANT_LIST", "002 HOLD NO_TENANT_LIST", "003 CLOSED -");
        assertThat(payment.calls())
                .containsExactly(
                        "tenants 2026-11-01",
                        "tenants 2026-12-01",
                        "tenants 2026-12-01",
                        "tenants 2026-12-01",
                        "tenants 2026-12-01");
        assertThat(result("001")).containsEntry("hold_reason", "NO_TENANT_LIST").containsEntry("compare_count", 4);
    }

    @Test
    @DisplayName("F-SET-03 E3 한 지자체를 저장하지 못하면 상태를 바꾸지 않고 다른 지자체는 확정한다")
    void continuesAfterSaveError() {
        bothHave(payment("PAY-1", "ITEM-1"));
        payment.answersTotals("001", UNSAVABLE);
        bothHave(paymentOf("002", "PAY-2", "ITEM-2"));

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "OPEN")
                .containsEntry("last_compared_at", null);
        assertThat(fixture.month("002", DECEMBER)).containsEntry("status", "CLOSED");
        assertThat(jdbc.sql("SELECT tenant_id FROM reconciliation_result")
                        .query(String.class)
                        .list())
                .containsExactly("002");
    }

    @Test
    @DisplayName("F-SET-03 확정한 달은 다시 비교하지 않고 바꾸지 않는다")
    void keepsClosedMonth() {
        bothHave(payment("PAY-1", "ITEM-1"));
        confirm.execute();
        Map<String, Object> closed = fixture.month("001", DECEMBER);

        payment.hasPaid(payment("PAY-2", "ITEM-2"));
        moveTo("2027-01-02T02:00:00+09:00");
        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).isEqualTo(closed);
        assertThat(payment.countCalls("totals 001")).isEqualTo(1);
    }

    @Test
    @DisplayName("D-SET-05 지자체 목록을 모두 저장한 달은 확정하지 못한 지자체가 있어도 목록을 다시 묻지 않고 비교한다")
    void listsTenantsOnce() {
        collect(payment("PAY-1", "ITEM-1"));
        payment.hasPaid(payment("PAY-1", item("ITEM-1", 3_000, 3_000, 0)).build());
        confirm.execute();
        moveTo("2027-01-02T02:00:00+09:00");
        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "HOLD");
        assertThat(payment.countCalls("tenants 2026-12-01")).isEqualTo(1);
        assertThat(fixture.count("reconciliation_result")).isEqualTo(2);
    }

    @Test
    @DisplayName("D-SET-05 지자체 목록을 모두 저장한 달에 새 지자체의 이벤트가 늦게 와도 다음 날 비교해 확정한다")
    void closesLateTenant() {
        bothHave(payment("PAY-1", "ITEM-1"));
        confirm.execute();

        moveTo("2027-01-02T02:00:00+09:00");
        bothHave(paymentOf("002", "PAY-2", "ITEM-2"));
        confirm.execute();

        assertThat(fixture.month("002", DECEMBER)).containsEntry("status", "CLOSED");
    }

    @Test
    @DisplayName("D-SET-05 지자체 목록을 끝내 받지 못한 달은 달이 바뀌어도 목록부터 다시 본다")
    void listsTenantsAgainNextMonth() {
        moveTo("2027-01-31T02:00:00+09:00");
        bothHave(payment("PAY-1", "ITEM-1"));
        fixture.closeMonth("001", DECEMBER);
        payment.hasPaid(paymentOf("002", "PAY-2", "ITEM-2"));
        payment.fails("tenants 2026-12-01", 4);
        confirm.execute();

        moveTo("2027-02-01T02:00:00+09:00");
        confirm.execute();

        assertThat(fixture.month("002", DECEMBER)).containsEntry("status", "CLOSED");
        assertThat(jdbc.sql(
                                "SELECT settlement_month::text FROM monthly_tenant_list WHERE saved_at IS NOT NULL ORDER BY 1")
                        .query(String.class)
                        .list())
                .containsExactly("2026-11-01", "2026-12-01", "2027-01-01");
    }

    @Test
    @DisplayName("F-SET-03 E2 보류한 날의 7일 뒤에 한 번만 알린다")
    void alertsHeldMonthOnce() {
        collect(payment("PAY-1", "ITEM-1"));
        moveTo("2027-01-01T02:01:00+09:00");
        confirm.execute();

        moveTo("2027-01-07T02:00:00+09:00");
        confirm.execute();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();

        moveTo("2027-01-08T02:00:00+09:00");
        confirm.execute();
        moveTo("2027-01-09T02:00:00+09:00");
        confirm.execute();

        JsonNode payload = onlyAlert();
        assertThat(payload.get("businessId").asString()).isEqualTo("001:2026-12");
        assertThat(payload.get("params").get("status").asString()).isEqualTo("HOLD");
        assertThat(payload.get("params").get("holdReason").asString()).isEqualTo("MISMATCH");
        assertThat(payload.get("params").get("holdStartedAt").asString()).isEqualTo("2027-01-01T02:01:00+09:00");
    }

    @Test
    @DisplayName("F-SET-03 E2 저장하지 못해 다음 달 8일까지 집계 중인 달도 한 번만 알린다")
    void alertsOpenMonthOnce() {
        collect(payment("PAY-1", "ITEM-1"));
        payment.answersTotals("001", UNSAVABLE);

        moveTo("2027-01-07T02:00:00+09:00");
        confirm.execute();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();

        moveTo("2027-01-08T02:00:00+09:00");
        confirm.execute();
        moveTo("2027-01-09T02:00:00+09:00");
        confirm.execute();

        JsonNode params = onlyAlert().get("params");
        assertThat(params.get("status").asString()).isEqualTo("OPEN");
        assertThat(params.has("holdReason")).isFalse();
    }

    private void bothHave(ReflectCollectionCommand paid) {
        payment.hasPaid(paid);
        collect(paid);
    }

    private void bothHave(ReflectRefundCommand refunded) {
        payment.hasRefunded(refunded);
        refundOf(refunded);
    }

    private void collect(ReflectCollectionCommand paid) {
        reflectCollection.execute(paid);
    }

    private void refundOf(ReflectRefundCommand refunded) {
        reflectRefund.execute(refunded);
    }

    private static ReflectCollectionCommand paymentOf(String tenantId, String paymentId, String paymentItemId) {
        return payment(paymentId, item(paymentItemId, 3_000, 2_100, 900))
                .tenantId(tenantId)
                .build();
    }

    private void moveTo(String time) {
        clock.moveTo(OffsetDateTime.parse(time).toZonedDateTime());
    }

    /** 그 지자체의 마지막 비교 기록 */
    private Map<String, Object> result(String tenantId) {
        return jdbc.sql("SELECT * FROM reconciliation_result WHERE tenant_id = ? ORDER BY run_date DESC LIMIT 1")
                .param(tenantId)
                .query()
                .singleRow();
    }

    private JsonNode holdDetail(String tenantId) {
        return new JsonMapper()
                .readTree(jdbc.sql("SELECT hold_detail FROM monthly_settlement WHERE tenant_id = ?")
                        .param(tenantId)
                        .query(String.class)
                        .single());
    }

    private JsonNode onlyAlert() {
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
        JsonNode payload = OutboxEvents.all(jdbc).getFirst().payload();
        assertThat(payload.toString()).contains("SET_UNCLOSED_OVERDUE", "NORMAL");
        assertThat(payload.get("params").get("settlementMonth").asString()).isEqualTo("2026-12");
        return payload;
    }
}
