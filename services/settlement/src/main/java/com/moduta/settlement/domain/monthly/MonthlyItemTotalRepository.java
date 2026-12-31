package com.moduta.settlement.domain.monthly;

import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.SplitAmount;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 지자체·정산월의 항목 종류별 합계(ERD 3.2). 월 정산을 먼저 바꾼 트랜잭션에서 함께 올린다. */
@Repository
@RequiredArgsConstructor
public class MonthlyItemTotalRepository {

    private final JdbcClient jdbc;

    public void addCollection(String tenantId, LocalDate month, ItemType type, SplitAmount amount) {
        jdbc.sql("""
                INSERT INTO monthly_item_total AS t
                    (tenant_id, settlement_month, item_type, collect_count, collect_amount, collect_card_amount,
                     collect_mileage_amount)
                VALUES (:tenantId, :month, :type, 1, :total, :card, :mileage)
                ON CONFLICT (tenant_id, settlement_month, item_type) DO UPDATE
                SET collect_count = t.collect_count + 1, collect_amount = t.collect_amount + EXCLUDED.collect_amount,
                    collect_card_amount = t.collect_card_amount + EXCLUDED.collect_card_amount,
                    collect_mileage_amount = t.collect_mileage_amount + EXCLUDED.collect_mileage_amount
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("type", type.name())
                .param("total", amount.total())
                .param("card", amount.card())
                .param("mileage", amount.mileage())
                .update();
    }

    public void addRefund(String tenantId, LocalDate month, ItemType type, SplitAmount amount) {
        jdbc.sql("""
                INSERT INTO monthly_item_total AS t
                    (tenant_id, settlement_month, item_type, refund_count, refund_amount, refund_card_amount,
                     refund_mileage_amount)
                VALUES (:tenantId, :month, :type, 1, :total, :card, :mileage)
                ON CONFLICT (tenant_id, settlement_month, item_type) DO UPDATE
                SET refund_count = t.refund_count + 1, refund_amount = t.refund_amount + EXCLUDED.refund_amount,
                    refund_card_amount = t.refund_card_amount + EXCLUDED.refund_card_amount,
                    refund_mileage_amount = t.refund_mileage_amount + EXCLUDED.refund_mileage_amount
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("type", type.name())
                .param("total", amount.total())
                .param("card", amount.card())
                .param("mileage", amount.mileage())
                .update();
    }
}
