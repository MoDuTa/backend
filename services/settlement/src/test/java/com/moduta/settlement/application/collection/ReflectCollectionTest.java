package com.moduta.settlement.application.collection;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.JANUARY;
import static com.moduta.settlement.SettlementTestConfig.PAID_AT;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static com.moduta.settlement.SettlementTestConfig.refund;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand.Item;
import com.moduta.settlement.application.refund.ReflectRefund;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SettlementTest
class ReflectCollectionTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    ReflectRefund reflectRefund;

    @Autowired
    SettlementFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-SET-04 3단계 결제 항목마다 결제가 끝난 달의 합계와 항목 종류별 합계에 더한다")
    void addsEachItem() {
        reflectCollection.execute(payment(
                        "PAY-1",
                        item("ITEM-1", 3_000, 2_100, 900),
                        new Item("ITEM-2", ItemType.ARREARS, 500, 0, 500),
                        new Item("ITEM-3", ItemType.ARREARS, 700, 700, 0))
                .build());

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "OPEN")
                .containsEntry("revision", 3L)
                .containsEntry("collect_count", 3)
                .containsEntry("collect_amount", 4_200L)
                .containsEntry("collect_card_amount", 2_800L)
                .containsEntry("collect_mileage_amount", 1_400L)
                .containsEntry("refund_count", 0);
        assertThat(fixture.itemTotal("001", DECEMBER, ItemType.PASS)).containsEntry("collect_amount", 3_000L);
        assertThat(fixture.itemTotal("001", DECEMBER, ItemType.ARREARS))
                .containsEntry("collect_count", 2)
                .containsEntry("collect_amount", 1_200L);
        assertThat(fixture.row("SELECT * FROM collection_item WHERE payment_item_id = 'ITEM-2'"))
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("item_type", "ARREARS")
                .containsEntry("source", "EVENT");
        assertThat(fixture.count("anomaly_case")).isZero();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "2026-12-31T14:59:59.999999Z, 2026-12-01",
        // DB는 마이크로초까지 저장한다. 반올림하면 다음 달이 된다
        "2026-12-31T14:59:59.999999900Z, 2026-12-01",
        "2026-12-31T15:00:00Z, 2027-01-01",
        "2027-01-01T00:00:00+09:00, 2027-01-01",
    })
    @DisplayName("F-SET-04 3단계 결제 종료 시각의 한국 시간 달에 더한다")
    void usesKoreanMonth(OffsetDateTime closedAt, String month) {
        reflectCollection.execute(payment("PAY-1", item("ITEM-1", 3_000, 2_100, 900))
                .closedAt(closedAt)
                .build());

        assertThat(fixture.row("SELECT settlement_month::text FROM monthly_settlement"))
                .containsEntry("settlement_month", month);
    }

    @Test
    @DisplayName("F-SET-04 3단계 보류인 달에도 더하고, 다른 지자체의 합계는 바꾸지 않는다")
    void addsToHeldMonth() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        reflectCollection.execute(payment("PAY-2", item("ITEM-2", 1_000, 1_000, 0))
                .tenantId("002")
                .build());
        fixture.holdMonth("001", DECEMBER);

        reflectCollection.execute(payment("PAY-3", "ITEM-3"));

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "HOLD")
                .containsEntry("collect_amount", 6_000L);
        assertThat(fixture.month("002", DECEMBER)).containsEntry("collect_amount", 1_000L);
    }

    @Test
    @DisplayName("F-SET-04 4단계 기다리던 환불을 환불이 완료된 달에서 한 번만 뺀다")
    void releasesWaitingRefunds() {
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-2").build());
        reflectRefund.execute(refund("REF-2", "PAY-1", "ITEM-2")
                .completedAt(OffsetDateTime.parse("2027-01-02T09:00:00+09:00"))
                .source(RecordSource.RECON)
                .build());
        ReflectCollectionCommand payment = payment(
                        "PAY-1", item("ITEM-1", 3_000, 2_100, 900), item("ITEM-2", 3_000, 2_100, 900))
                .build();

        reflectCollection.execute(payment);
        reflectCollection.execute(payment);

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("collect_count", 2)
                .containsEntry("refund_count", 1)
                .containsEntry("refund_card_amount", 700L)
                .containsEntry("refund_mileage_amount", 300L)
                .containsEntry("pending_refund_count", 0);
        assertThat(fixture.month("001", JANUARY))
                .containsEntry("collect_count", 0)
                .containsEntry("refund_count", 1)
                .containsEntry("pending_refund_count", 0);
        assertThat(fixture.count("pending_refund")).isZero();
        assertThat(fixture.row("SELECT * FROM refund_item WHERE refund_id = 'REF-2'"))
                .containsEntry("was_pending", true)
                .containsEntry("source", "RECON");
        assertThat(fixture.row("SELECT * FROM collection_item WHERE payment_item_id = 'ITEM-2'"))
                .containsEntry("refunded_card_amount", 1_400)
                .containsEntry("refunded_mileage_amount", 600);
    }

    @Test
    @DisplayName("F-SET-04 4단계 보류인 달의 대기 환불도 꺼내서 뺀다")
    void releasesIntoHeldMonth() {
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());
        fixture.holdMonth("001", DECEMBER);

        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        reflectRefund.execute(refund("REF-2", "PAY-1", "ITEM-1").build());

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "HOLD")
                .containsEntry("collect_count", 1)
                .containsEntry("refund_count", 2)
                .containsEntry("pending_refund_count", 0);
    }

    @Test
    @DisplayName("F-SET-04 4단계 기다리던 환불이 합쳐서 원 금액을 넘으면 넘는 환불만 대기에서 지우고 격리한다")
    void isolatesWaitingRefundOverLimit() {
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());
        reflectRefund.execute(refund("REF-2", "PAY-1", "ITEM-1")
                .amount(2_000)
                .cardCancelAmount(1_500)
                .mileageRestoreAmount(500)
                .build());

        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("refund_count", 1)
                .containsEntry("refund_amount", 1_000L)
                .containsEntry("pending_refund_count", 0);
        assertThat(fixture.count("pending_refund")).isZero();
        assertThat(fixture.row("SELECT * FROM anomaly_case"))
                .containsEntry("target_type", "REFUND")
                .containsEntry("target_id", "REF-2")
                .containsEntry("reason", "OVER_LIMIT");
    }

    @Test
    @DisplayName("F-SET-04 4단계 기다리던 환불이 원 수납과 다르면 대기에서 지우고 처음 받은 값으로 격리한다")
    void isolatesWaitingRefundOfOtherOrigin() {
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1")
                .itemType(ItemType.ARREARS)
                .source(RecordSource.RECON)
                .build());

        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("collect_count", 1)
                .containsEntry("refund_count", 0)
                .containsEntry("pending_refund_count", 0);
        assertThat(fixture.count("pending_refund")).isZero();
        assertThat(fixture.row("SELECT * FROM anomaly_case"))
                .containsEntry("reason", "ORIGIN_MISMATCH")
                .containsEntry("source", "RECON");
        assertThat(received()).isEqualTo(JSON.readTree("""
                        {"refundId":"REF-1","paymentId":"PAY-1","paymentItemId":"ITEM-1","tenantId":"001",
                         "itemType":"ARREARS","amount":1000,"cardCancelAmount":700,"mileageRestoreAmount":300,
                         "completedAt":"2026-12-05T09:00:03+09:00"}"""));
    }

    @Test
    @DisplayName("F-SET-04 E1 이미 채운 항목을 이벤트로 다시 받아도 기존 반영을 그대로 둔다")
    void ignoresRepeated() {
        reflectCollection.execute(payment("PAY-1", item("ITEM-1", 3_000, 2_100, 900))
                .source(RecordSource.RECON)
                .build());
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());

        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("collect_count", 1)
                .containsEntry("revision", 2L);
        assertThat(fixture.row("SELECT * FROM collection_item")).containsEntry("source", "RECON");
        assertThat(fixture.count("anomaly_case")).isZero();
    }

    static Stream<Arguments> differentPayments() {
        return Stream.of(
                Arguments.of("결제 번호", payment("PAY-2", item("ITEM-1", 3_000, 2_100, 900))),
                Arguments.of(
                        "지자체",
                        payment("PAY-1", item("ITEM-1", 3_000, 2_100, 900)).tenantId("002")),
                Arguments.of("항목 종류", payment("PAY-1", new Item("ITEM-1", ItemType.ARREARS, 3_000, 2_100, 900))),
                Arguments.of(
                        "결제 종료 시각",
                        payment("PAY-1", item("ITEM-1", 3_000, 2_100, 900)).closedAt(PAID_AT.plusNanos(1_000))),
                Arguments.of("금액", payment("PAY-1", item("ITEM-1", 4_000, 3_100, 900))),
                Arguments.of("카드와 마일리지의 몫", payment("PAY-1", item("ITEM-1", 3_000, 2_000, 1_000))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("differentPayments")
    @DisplayName("F-SET-04 E1 같은 항목인데 값이 다르면 반영하지 않고 격리한다")
    void isolatesDifferentValue(String field, ReflectCollectionCommand.ReflectCollectionCommandBuilder different) {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        reflectCollection.execute(different.build());

        assertThat(fixture.row("SELECT * FROM monthly_settlement")).containsEntry("collect_amount", 3_000L);
        assertThat(fixture.row("SELECT * FROM anomaly_case"))
                .containsEntry("target_type", "COLLECTION")
                .containsEntry("target_id", "ITEM-1")
                .containsEntry("reason", "VALUE_MISMATCH");
    }

    @Test
    @DisplayName("F-SET-04 E1·D-SET-15 격리한 항목을 다시 받으면 횟수만 올리고 ROOT 경보는 한 번만 보낸다")
    void alertsOnce() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        ReflectCollectionCommand different =
                payment("PAY-1", item("ITEM-1", 4_000, 3_100, 900)).build();

        reflectCollection.execute(different);
        clock.advance(Duration.ofMinutes(5));
        reflectCollection.execute(different);

        assertThat(fixture.row("""
                SELECT seen_count, first_seen_at = CAST('2026-12-24T09:00:00+09:00' AS timestamptz) AS first,
                       last_seen_at = CAST('2026-12-24T09:05:00+09:00' AS timestamptz) AS last, settlement_month::text
                FROM anomaly_case
                """))
                .containsEntry("seen_count", 2)
                .containsEntry("first", true)
                .containsEntry("last", true)
                .containsEntry("settlement_month", "2026-12-01");
        assertThat(received()).isEqualTo(JSON.readTree("""
                        {"paymentId":"PAY-1","paymentItemId":"ITEM-1","tenantId":"001","itemType":"PASS","amount":4000,
                         "cardAmount":3100,"mileageAmount":900,"closedAt":"2026-12-01T10:01:12+09:00"}"""));
        List<OutboxEvents.Saved> alerts = OutboxEvents.all(jdbc);
        assertThat(alerts).hasSize(1);
        OutboxEvents.Saved alert = alerts.getFirst();
        assertThat(alert.eventType()).isEqualTo("EV-COM-01");
        assertThat(alert.topic()).isEqualTo("central.settlement.ops-alert-requested");
        assertThat(alert.tenantId()).isEqualTo("001");
        assertThat(alert.messageKey())
                .isEqualTo(alert.payload().get("causeId").asString())
                .hasSize(36);
        assertThat(alert.payload()).isEqualTo(JSON.readTree("""
                        {"alertType":"SET_ANOMALY_ISOLATED","target":"ROOT","occurredAt":"%s","validUntil":"%s",
                         "priority":"URGENT","causeId":"%s","businessId":"ITEM-1",
                         "params":{"tenantId":"001","settlementMonth":"2026-12","targetType":"COLLECTION",
                                   "reason":"VALUE_MISMATCH","source":"EVENT"}}""".formatted(
                        "2026-12-24T09:00:00+09:00", "2026-12-25T09:00:00+09:00", alert.messageKey())));
    }

    static Stream<Arguments> invalidAmounts() {
        return Stream.of(
                Arguments.of("항목 금액이 비었음", null, 2_100, 900),
                Arguments.of("카드 결제액이 비었음", 3_000, null, 900),
                Arguments.of("마일리지 사용액이 비었음", 3_000, 2_100, null),
                Arguments.of("합이 다름", 3_000, 2_100, 800),
                Arguments.of("음수", 3_000, 3_100, -100),
                Arguments.of("0원", 0, 0, 0),
                Arguments.of("정수 범위를 넘는 합", -2, Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidAmounts")
    @DisplayName("F-SET-04 2단계·E1 금액이 맞지 않는 항목만 격리하고 같은 결제의 나머지 항목은 반영한다")
    void isolatesInvalidAmount(
            String problem, @Nullable Integer amount, @Nullable Integer card, @Nullable Integer mileage) {
        reflectCollection.execute(payment(
                        "PAY-1",
                        item("ITEM-1", 3_000, 2_100, 900),
                        new Item("ITEM-2", ItemType.PASS, amount, card, mileage),
                        item("ITEM-3", 1_000, 1_000, 0))
                .build());

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("collect_count", 2)
                .containsEntry("collect_amount", 4_000L);
        assertThat(fixture.row("SELECT * FROM anomaly_case"))
                .containsEntry("target_id", "ITEM-2")
                .containsEntry("reason", "INVALID_AMOUNT");
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
    }

    @Test
    @DisplayName("D-SET-22 항목 하나를 저장하다 오류가 나면 이상 건과 경보까지 결제 전체를 되돌린다")
    void rollsBackWholePayment() {
        String tooLong = "A".repeat(41);
        ReflectCollectionCommand payment = payment(
                        "PAY-1",
                        item("ITEM-1", 3_000, 2_100, 900),
                        item("ITEM-2", 3_000, 2_100, 0),
                        item(tooLong, 1_000, 1_000, 0))
                .build();

        assertThatExceptionOfType(DataAccessException.class).isThrownBy(() -> reflectCollection.execute(payment));

        assertThat(fixture.count("monthly_settlement")).isZero();
        assertThat(fixture.count("collection_item")).isZero();
        assertThat(fixture.count("anomaly_case")).isZero();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("F-SET-04 E2 이미 확정한 달의 새 수납은 반영하지 않고 격리한다. 확정 전에 반영한 수납은 다시 와도 이상 건이 아니다")
    void isolatesClosedMonth() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        fixture.closeMonth("001", DECEMBER);

        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        assertThat(fixture.count("anomaly_case")).isZero();
        reflectCollection.execute(payment("PAY-2", "ITEM-2"));

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("collect_amount", 3_000L)
                .containsEntry("settlement_amount", 3_000L);
        assertThat(fixture.count("collection_item")).isOne();
        assertThat(fixture.row("SELECT * FROM anomaly_case"))
                .containsEntry("target_id", "ITEM-2")
                .containsEntry("reason", "CLOSED_MONTH");
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
    }

    private JsonNode received() {
        return JSON.readTree(jdbc.sql("SELECT received::text FROM anomaly_case")
                .query(String.class)
                .single());
    }
}
