package com.moduta.settlement.application.refund;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.JANUARY;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static com.moduta.settlement.SettlementTestConfig.refund;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import java.time.OffsetDateTime;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@SettlementTest
class ReflectRefundTest {

    private static final OffsetDateTime NEXT_MONTH = OffsetDateTime.parse("2027-01-01T00:00:00+09:00");

    @Autowired
    ReflectRefund reflectRefund;

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    SettlementFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-SET-05 3단계 환불이 완료된 달에서 빼고, 원 결제의 달은 이미 확정했어도 그대로 둔다")
    void subtractsFromRefundMonth() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        fixture.closeMonth("001", DECEMBER);

        reflectRefund.execute(
                refund("REF-1", "PAY-1", "ITEM-1").completedAt(NEXT_MONTH).build());

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("refund_count", 0)
                .containsEntry("settlement_amount", 3_000L);
        assertThat(fixture.month("001", JANUARY))
                .containsEntry("status", "OPEN")
                .containsEntry("revision", 1L)
                .containsEntry("collect_count", 0)
                .containsEntry("refund_count", 1)
                .containsEntry("refund_amount", 1_000L)
                .containsEntry("refund_card_amount", 700L)
                .containsEntry("refund_mileage_amount", 300L);
        assertThat(fixture.itemTotal("001", JANUARY, ItemType.PASS)).containsEntry("refund_amount", 1_000L);
        assertThat(fixture.row("SELECT * FROM refund_item")).containsEntry("was_pending", false);
        assertThat(fixture.row("SELECT * FROM collection_item"))
                .containsEntry("refunded_card_amount", 700)
                .containsEntry("refunded_mileage_amount", 300);
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("F-SET-05 2단계 나눠서 돌려준 금액의 누계가 원 금액과 같아질 때까지 뺀다")
    void subtractsUpToOrigin() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());
        reflectRefund.execute(refund("REF-2", "PAY-1", "ITEM-1")
                .amount(2_000)
                .cardCancelAmount(1_400)
                .mileageRestoreAmount(600)
                .build());

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("refund_count", 2)
                .containsEntry("refund_amount", 3_000L);
        assertThat(fixture.count("anomaly_case")).isZero();
    }

    @ParameterizedTest(name = "카드 {0}원, 마일리지 {1}P")
    @CsvSource({"1401, 0", "0, 601"})
    @DisplayName("F-SET-05 2단계·E1 카드와 마일리지 가운데 하나라도 누계가 원 금액을 넘으면 격리한다")
    void isolatesOverLimit(int card, int mileage) {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());
        ReflectRefundCommand over = refund("REF-2", "PAY-1", "ITEM-1")
                .amount(card + mileage)
                .cardCancelAmount(card)
                .mileageRestoreAmount(mileage)
                .build();

        reflectRefund.execute(over);
        reflectRefund.execute(over);

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("refund_count", 1)
                .containsEntry("refund_amount", 1_000L);
        assertThat(fixture.row("SELECT * FROM anomaly_case"))
                .containsEntry("target_type", "REFUND")
                .containsEntry("target_id", "REF-2")
                .containsEntry("payment_item_id", "ITEM-1")
                .containsEntry("reason", "OVER_LIMIT")
                .containsEntry("seen_count", 2);
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).singleElement().satisfies(alert -> {
            assertThat(alert.payload().get("businessId").asString()).isEqualTo("REF-2");
            assertThat(alert.payload().get("params").get("targetType").asString())
                    .isEqualTo("REFUND");
        });
    }

    static Stream<Arguments> otherOrigins() {
        return Stream.of(
                Arguments.of("결제 번호", refund("REF-1", "PAY-2", "ITEM-1")),
                Arguments.of("지자체", refund("REF-1", "PAY-1", "ITEM-1").tenantId("002")),
                Arguments.of("항목 종류", refund("REF-1", "PAY-1", "ITEM-1").itemType(ItemType.ARREARS)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("otherOrigins")
    @DisplayName("F-SET-05 2단계·E1 원 수납과 다른 환불은 격리한다")
    void isolatesOtherOrigin(String field, ReflectRefundCommand.ReflectRefundCommandBuilder other) {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        reflectRefund.execute(other.build());

        assertThat(fixture.row("SELECT * FROM monthly_settlement")).containsEntry("refund_count", 0);
        assertThat(fixture.row("SELECT * FROM anomaly_case")).containsEntry("reason", "ORIGIN_MISMATCH");
    }

    static Stream<Arguments> invalidAmounts() {
        return Stream.of(
                Arguments.of("환불 금액이 비었음", null, 700, 300),
                Arguments.of("카드 취소액이 비었음", 1_000, null, 300),
                Arguments.of("마일리지 복구액이 비었음", 1_000, 700, null),
                Arguments.of("합이 다름", 1_000, 700, 200),
                Arguments.of("음수", 1_000, 1_100, -100),
                Arguments.of("0원", 0, 0, 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidAmounts")
    @DisplayName("F-SET-05 1단계·E1 금액이 맞지 않는 환불은 원 수납이 있든 없든 격리한다")
    void isolatesInvalidAmount(
            String problem, @Nullable Integer amount, @Nullable Integer card, @Nullable Integer mileage) {
        ReflectRefundCommand invalid = refund("REF-1", "PAY-1", "ITEM-1")
                .amount(amount)
                .cardCancelAmount(card)
                .mileageRestoreAmount(mileage)
                .build();

        reflectRefund.execute(invalid);
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        reflectRefund.execute(invalid);

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("refund_count", 0)
                .containsEntry("pending_refund_count", 0);
        assertThat(fixture.row("SELECT * FROM anomaly_case"))
                .containsEntry("reason", "INVALID_AMOUNT")
                .containsEntry("seen_count", 2);
    }

    @Test
    @DisplayName("F-SET-05 E1 이미 반영한 환불을 다시 받으면 그대로 두고, 값이 다르면 격리한다")
    void keepsReflected() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        reflectRefund.execute(
                refund("REF-1", "PAY-1", "ITEM-1").source(RecordSource.RECON).build());

        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());
        assertThat(fixture.count("anomaly_case")).isZero();
        reflectRefund.execute(
                refund("REF-1", "PAY-1", "ITEM-1").completedAt(NEXT_MONTH).build());

        assertThat(fixture.month("001", DECEMBER)).containsEntry("refund_count", 1);
        assertThat(fixture.count("monthly_settlement")).isOne();
        assertThat(fixture.row("SELECT * FROM anomaly_case")).containsEntry("reason", "VALUE_MISMATCH");
    }

    @Test
    @DisplayName("F-SET-05 E2 원 수납이 없으면 대기로 두고 환불이 완료된 달의 대기 건수만 올린다. 다시 받아도 한 건이다")
    void waitsForOrigin() {
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "OPEN")
                .containsEntry("revision", 1L)
                .containsEntry("pending_refund_count", 1)
                .containsEntry("refund_count", 0)
                .containsEntry("refund_amount", 0L);
        assertThat(fixture.count("pending_refund")).isOne();
        assertThat(fixture.count("monthly_item_total")).isZero();
        assertThat(fixture.count("anomaly_case")).isZero();
    }

    @Test
    @DisplayName("F-SET-05 E1·E2 대기 환불과 번호는 같은데 값이 다르면 대기를 그대로 두고 격리한다")
    void isolatesDifferentWaiting() {
        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());

        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-2").build());

        assertThat(fixture.row("SELECT * FROM pending_refund")).containsEntry("payment_item_id", "ITEM-1");
        assertThat(fixture.row("SELECT * FROM anomaly_case")).containsEntry("reason", "VALUE_MISMATCH");
    }

    @Test
    @DisplayName("F-SET-05 E3 환불이 완료된 달을 이미 확정했으면 원 수납이 있든 없든 반영하지 않고 격리한다")
    void isolatesClosedMonth() {
        reflectCollection.execute(payment("PAY-1", item("ITEM-1", 3_000, 2_100, 900))
                .closedAt(OffsetDateTime.parse("2026-11-30T23:59:59+09:00"))
                .build());
        fixture.closeMonth("001", DECEMBER);

        reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());
        reflectRefund.execute(refund("REF-2", "PAY-2", "ITEM-2").build());

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("refund_count", 0)
                .containsEntry("pending_refund_count", 0);
        assertThat(fixture.row("SELECT * FROM collection_item")).containsEntry("refunded_card_amount", 0);
        assertThat(fixture.count("pending_refund")).isZero();
        assertThat(jdbc.sql("SELECT target_id || ' ' || reason FROM anomaly_case ORDER BY target_id")
                        .query(String.class)
                        .list())
                .containsExactly("REF-1 CLOSED_MONTH", "REF-2 CLOSED_MONTH");
    }
}
