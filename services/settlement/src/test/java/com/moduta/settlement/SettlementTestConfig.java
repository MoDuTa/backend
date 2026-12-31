package com.moduta.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.fake.FakePayment;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/** 정산 시험이 함께 쓰는 시계와 자료 */
@TestConfiguration(proxyBeanMethods = false)
public class SettlementTestConfig {

    public static final OffsetDateTime START = OffsetDateTime.parse("2026-12-24T09:00:00+09:00");

    /** 시험이 주로 쓰는 결제 종료 시각과 그 정산월 */
    public static final OffsetDateTime PAID_AT = OffsetDateTime.parse("2026-12-01T10:01:12+09:00");

    public static final LocalDate DECEMBER = LocalDate.of(2026, 12, 1);
    public static final LocalDate JANUARY = LocalDate.of(2027, 1, 1);

    @Bean
    @Primary
    MovableClock movableClock() {
        return MovableClock.at("2026-12-24T09:00:00");
    }

    @Bean
    @Primary
    FakePayment fakePayment() {
        return new FakePayment();
    }

    @Bean
    SettlementFixture settlementFixture(JdbcClient jdbc) {
        return new SettlementFixture(jdbc);
    }

    /** 시험들이 시계와 가짜 payment를 함께 쓰므로, 앞 시험이 옮긴 시각과 넣은 거래가 남지 않게 한다. */
    static class SharedStateReset implements BeforeEachCallback {
        @Override
        public void beforeEach(ExtensionContext context) {
            SpringExtension.getApplicationContext(context)
                    .getBean(MovableClock.class)
                    .moveTo(START.toZonedDateTime());
            SpringExtension.getApplicationContext(context)
                    .getBean(FakePayment.class)
                    .reset();
        }
    }

    /** 어떤 순서로 반영했든 합계는 원장을 다시 센 값과 같아야 한다(NF-SET-01·02). */
    static class LedgerCheck implements AfterTestExecutionCallback {
        @Override
        public void afterTestExecution(ExtensionContext context) {
            if (context.getExecutionException().isEmpty()) {
                SpringExtension.getApplicationContext(context)
                        .getBean(SettlementFixture.class)
                        .assertBalanced();
            }
        }
    }

    /** 카드 2,100원과 마일리지 900P로 낸 이용권 하나의 결제 */
    public static ReflectCollectionCommand payment(String paymentId, String paymentItemId) {
        return payment(paymentId, item(paymentItemId, 3_000, 2_100, 900)).build();
    }

    public static ReflectCollectionCommand.ReflectCollectionCommandBuilder payment(
            String paymentId, ReflectCollectionCommand.Item... items) {
        return ReflectCollectionCommand.builder()
                .paymentId(paymentId)
                .tenantId("001")
                .closedAt(PAID_AT)
                .items(List.of(items))
                .source(RecordSource.EVENT);
    }

    public static ReflectCollectionCommand.Item item(String paymentItemId, int amount, int card, int mileage) {
        return new ReflectCollectionCommand.Item(paymentItemId, ItemType.PASS, amount, card, mileage);
    }

    /** 카드 700원과 마일리지 300P를 돌려준 이용권 환불 */
    public static ReflectRefundCommand.ReflectRefundCommandBuilder refund(
            String refundId, String paymentId, String paymentItemId) {
        return ReflectRefundCommand.builder()
                .refundId(refundId)
                .paymentId(paymentId)
                .paymentItemId(paymentItemId)
                .tenantId("001")
                .itemType(ItemType.PASS)
                .amount(1_000)
                .cardCancelAmount(700)
                .mileageRestoreAmount(300)
                .completedAt(OffsetDateTime.parse("2026-12-05T09:00:03+09:00"))
                .source(RecordSource.EVENT);
    }

    public record SettlementFixture(JdbcClient jdbc) {

        /** 지금까지의 합계로 확정한다. 그 달의 월 정산이 없으면 거래 없이 확정한 달로 만든다. */
        public void closeMonth(String tenantId, LocalDate month) {
            jdbc.sql("""
                    INSERT INTO monthly_settlement (tenant_id, settlement_month) VALUES (:tenantId, :month)
                    ON CONFLICT DO NOTHING
                    """).param("tenantId", tenantId).param("month", month).update();
            jdbc.sql("""
                    UPDATE monthly_settlement
                    SET status = 'CLOSED', closed_at = now(), net_card_amount = collect_card_amount - refund_card_amount,
                        net_mileage_amount = collect_mileage_amount - refund_mileage_amount,
                        settlement_amount = collect_amount - refund_amount
                    WHERE tenant_id = :tenantId AND settlement_month = :month
                    """).param("tenantId", tenantId).param("month", month).update();
        }

        public void holdMonth(String tenantId, LocalDate month) {
            jdbc.sql("""
                    UPDATE monthly_settlement SET status = 'HOLD', hold_reason = 'MISMATCH', hold_started_at = now()
                    WHERE tenant_id = :tenantId AND settlement_month = :month
                    """).param("tenantId", tenantId).param("month", month).update();
        }

        public Map<String, Object> month(String tenantId, LocalDate month) {
            return jdbc.sql("SELECT * FROM monthly_settlement WHERE tenant_id = ? AND settlement_month = ?")
                    .params(tenantId, month)
                    .query()
                    .singleRow();
        }

        public Map<String, Object> itemTotal(String tenantId, LocalDate month, ItemType type) {
            return jdbc.sql("""
                    SELECT * FROM monthly_item_total
                    WHERE tenant_id = ? AND settlement_month = ? AND item_type = ?
                    """).params(tenantId, month, type.name()).query().singleRow();
        }

        public Map<String, Object> row(String sql) {
            return jdbc.sql(sql).query().singleRow();
        }

        public int count(String table) {
            return jdbc.sql("SELECT count(*) FROM " + table)
                    .query(Integer.class)
                    .single();
        }

        /** 월 합계, 항목 종류별 합계, 원 항목의 환불 누계가 원장의 행을 다시 센 값과 다른 곳이 없는지 확인한다. */
        void assertBalanced() {
            assertThat(jdbc.sql("""
                    WITH ledger AS (
                        SELECT tenant_id, settlement_month, item_type, 1 AS c, card_amount AS cc, mileage_amount AS cm,
                               0 AS r, 0 AS rc, 0 AS rm, 0 AS p
                        FROM collection_item
                        UNION ALL
                        SELECT tenant_id, settlement_month, item_type, 0, 0, 0, 1, card_cancel_amount,
                               mileage_restore_amount, 0
                        FROM refund_item
                        UNION ALL
                        SELECT tenant_id, settlement_month, item_type, 0, 0, 0, 0, 0, 0, 1 FROM pending_refund
                    ), by_month AS (
                        SELECT tenant_id, settlement_month, sum(c) c, sum(cc) cc, sum(cm) cm, sum(r) r, sum(rc) rc,
                               sum(rm) rm, sum(p) p
                        FROM ledger GROUP BY 1, 2
                    ), by_type AS (
                        SELECT tenant_id, settlement_month, item_type, sum(c) c, sum(cc) cc, sum(cm) cm, sum(r) r,
                               sum(rc) rc, sum(rm) rm
                        FROM ledger GROUP BY 1, 2, 3 HAVING sum(c) + sum(r) > 0
                    )
                    SELECT 'month ' || tenant_id || ' ' || settlement_month
                    FROM monthly_settlement m FULL JOIN by_month l USING (tenant_id, settlement_month)
                    WHERE (m.collect_count, m.collect_card_amount, m.collect_mileage_amount, m.refund_count,
                           m.refund_card_amount, m.refund_mileage_amount, m.pending_refund_count)
                          IS DISTINCT FROM (COALESCE(l.c, 0), COALESCE(l.cc, 0), COALESCE(l.cm, 0), COALESCE(l.r, 0),
                                            COALESCE(l.rc, 0), COALESCE(l.rm, 0), COALESCE(l.p, 0))
                    UNION ALL
                    SELECT 'type ' || tenant_id || ' ' || settlement_month || ' ' || item_type
                    FROM monthly_item_total t FULL JOIN by_type l USING (tenant_id, settlement_month, item_type)
                    WHERE (t.collect_count, t.collect_card_amount, t.collect_mileage_amount, t.refund_count,
                           t.refund_card_amount, t.refund_mileage_amount)
                          IS DISTINCT FROM (l.c, l.cc, l.cm, l.r, l.rc, l.rm)
                    UNION ALL
                    SELECT 'origin ' || payment_item_id
                    FROM collection_item i LEFT JOIN (
                        SELECT payment_item_id, sum(card_cancel_amount) rc, sum(mileage_restore_amount) rm
                        FROM refund_item GROUP BY 1
                    ) r USING (payment_item_id)
                    WHERE (i.refunded_card_amount, i.refunded_mileage_amount)
                          IS DISTINCT FROM (COALESCE(r.rc, 0), COALESCE(r.rm, 0))
                    """).query(String.class).list()).as("원장과 다른 합계").isEmpty();
        }
    }
}
