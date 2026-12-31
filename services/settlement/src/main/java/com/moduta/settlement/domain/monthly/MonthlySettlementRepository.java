package com.moduta.settlement.domain.monthly;

import com.moduta.settlement.domain.SplitAmount;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * 지자체·정산월 하나의 정산 상태와 합계(ERD 3.1). 확정은 비교할 때 읽은 {@code revision}으로 하므로 바꿀 때마다 1 올린다.
 *
 * <p>확정한 달은 바꾸지 않고 0을 돌려준다.
 */
@Repository
public class MonthlySettlementRepository {

    /** 매일 같은 시각에 확인하므로 시각이 아니라 한국 날짜로 7일을 센다(D-SET-05). */
    private static final String OVERDUE = """
            ops_alerted_at IS NULL AND status <> 'CLOSED'
              AND (CAST(hold_started_at AT TIME ZONE 'Asia/Seoul' AS date) <= CAST(:today AS date) - 7
                   OR (status = 'OPEN'
                       AND CAST(:today AS date) >= CAST(settlement_month + INTERVAL '1 month' AS date) + 7))
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final MonthlySettlementRowMapper row;

    public MonthlySettlementRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.row = new MonthlySettlementRowMapper(json);
    }

    public Optional<MonthlySettlement> find(String tenantId, LocalDate month) {
        return jdbc.sql("SELECT * FROM monthly_settlement WHERE tenant_id = :tenantId AND settlement_month = :month")
                .param("tenantId", tenantId)
                .param("month", month)
                .query(row)
                .optional();
    }

    /** 이 달까지의 정산월 가운데 확정하지 못한 지자체가 있는 달. 이른 달부터 준다(D-SET-10). */
    public List<LocalDate> findUnclosedMonths(LocalDate lastMonth) {
        return jdbc.sql("""
                SELECT DISTINCT settlement_month FROM monthly_settlement
                WHERE status <> 'CLOSED' AND settlement_month <= :lastMonth
                ORDER BY settlement_month
                """)
                .param("lastMonth", lastMonth)
                .query(LocalDate.class)
                .list();
    }

    /** 그 달을 아직 확정하지 못한 지자체 */
    public List<String> findUnclosedTenants(LocalDate month) {
        return jdbc.sql("""
                SELECT tenant_id FROM monthly_settlement
                WHERE status <> 'CLOSED' AND settlement_month = :month
                ORDER BY tenant_id
                """).param("month", month).query(String.class).list();
    }

    /** 그 달의 첫 수납이나 환불이면 집계 중으로 만든다. */
    public void createIfAbsent(String tenantId, LocalDate month) {
        jdbc.sql("""
                INSERT INTO monthly_settlement (tenant_id, settlement_month) VALUES (:tenantId, :month)
                ON CONFLICT (tenant_id, settlement_month) DO NOTHING
                """).param("tenantId", tenantId).param("month", month).update();
    }

    public int addCollectionIfNotClosed(String tenantId, LocalDate month, SplitAmount amount) {
        return jdbc.sql("""
                UPDATE monthly_settlement
                SET revision = revision + 1, collect_count = collect_count + 1,
                    collect_amount = collect_amount + :total, collect_card_amount = collect_card_amount + :card,
                    collect_mileage_amount = collect_mileage_amount + :mileage
                WHERE tenant_id = :tenantId AND settlement_month = :month AND status <> 'CLOSED'
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("total", amount.total())
                .param("card", amount.card())
                .param("mileage", amount.mileage())
                .update();
    }

    public int addRefundIfNotClosed(String tenantId, LocalDate month, SplitAmount amount) {
        return addRefund(tenantId, month, amount, 0);
    }

    /** 기다리던 환불을 대기 건수에서 빼면서 합계에 더한다. */
    public int addWaitingRefundIfNotClosed(String tenantId, LocalDate month, SplitAmount amount) {
        return addRefund(tenantId, month, amount, 1);
    }

    /** 대기 환불은 건수만 세고 합계에 넣지 않는다(D-SET-14). */
    public int addPendingIfNotClosed(String tenantId, LocalDate month) {
        return changePending(tenantId, month, 1);
    }

    /** 반영할 수 없는 대기 환불을 건수에서 뺀다. */
    public int removePendingIfNotClosed(String tenantId, LocalDate month) {
        return changePending(tenantId, month, -1);
    }

    private int addRefund(String tenantId, LocalDate month, SplitAmount amount, int releasedPending) {
        return jdbc.sql("""
                UPDATE monthly_settlement
                SET revision = revision + 1, pending_refund_count = pending_refund_count - :releasedPending,
                    refund_count = refund_count + 1, refund_amount = refund_amount + :total,
                    refund_card_amount = refund_card_amount + :card,
                    refund_mileage_amount = refund_mileage_amount + :mileage
                WHERE tenant_id = :tenantId AND settlement_month = :month AND status <> 'CLOSED'
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("releasedPending", releasedPending)
                .param("total", amount.total())
                .param("card", amount.card())
                .param("mileage", amount.mileage())
                .update();
    }

    private int changePending(String tenantId, LocalDate month, int change) {
        return jdbc.sql("""
                UPDATE monthly_settlement
                SET revision = revision + 1, pending_refund_count = pending_refund_count + :change
                WHERE tenant_id = :tenantId AND settlement_month = :month AND status <> 'CLOSED'
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("change", change)
                .update();
    }

    /**
     * payment와 비교한 시각을 남기고 행을 잠근다. 같은 트랜잭션에서 이어서 확정하거나 보류한다.
     *
     * @return 이미 확정했으면 0
     */
    public int markComparedIfNotClosed(String tenantId, LocalDate month, OffsetDateTime comparedAt) {
        return jdbc.sql("""
                UPDATE monthly_settlement SET last_compared_at = :comparedAt
                WHERE tenant_id = :tenantId AND settlement_month = :month AND status <> 'CLOSED'
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("comparedAt", comparedAt)
                .update();
    }

    /**
     * 비교한 합계로 확정한다(F-SET-03 4단계).
     *
     * @param compared payment와 같았던 월 정산. 그 뒤에 새 반영이 있었으면 확정하지 않는다
     * @return 확정하지 못했으면 0
     */
    public int closeIfUnchanged(MonthlySettlement compared, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE monthly_settlement
                SET status = 'CLOSED', closed_at = :closedAt, net_card_amount = :netCard,
                    net_mileage_amount = :netMileage, settlement_amount = :settlement, hold_reason = NULL,
                    hold_detail = NULL
                WHERE tenant_id = :tenantId AND settlement_month = :month AND status IN ('OPEN', 'HOLD')
                  AND revision = :revision AND pending_refund_count = 0
                """)
                .param("tenantId", compared.tenantId())
                .param("month", compared.settlementMonth())
                .param("revision", compared.revision())
                .param("netCard", compared.totals().netCardAmount())
                .param("netMileage", compared.totals().netMileageAmount())
                .param("settlement", compared.totals().settlementAmount())
                .param("closedAt", closedAt)
                .update();
    }

    /** 보류한다. 이미 보류한 달은 까닭과 내용만 바꾸고 처음 보류한 시각을 둔다(F-SET-03 5단계). */
    public int holdIfNotClosed(
            String tenantId, LocalDate month, HoldReason reason, @Nullable HoldDetail detail, OffsetDateTime heldAt) {
        return jdbc.sql("""
                UPDATE monthly_settlement
                SET status = 'HOLD', hold_reason = :reason, hold_detail = CAST(:detail AS jsonb),
                    hold_started_at = COALESCE(hold_started_at, :heldAt)
                WHERE tenant_id = :tenantId AND settlement_month = :month AND status IN ('OPEN', 'HOLD')
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("reason", reason.name())
                .param("detail", detail == null ? null : json.writeValueAsString(detail))
                .param("heldAt", heldAt)
                .update();
    }

    /** 7일 뒤에도 확정하지 못했고 아직 알리지 않은 월 정산(F-SET-03 E2) */
    public List<MonthlySettlement> findOverdue(LocalDate today) {
        return jdbc.sql("SELECT * FROM monthly_settlement WHERE " + OVERDUE + " ORDER BY settlement_month, tenant_id")
                .param("today", today)
                .query(row)
                .list();
    }

    /**
     * 알린 것으로 표시한다. 두 pod가 함께 확인해도 하나만 알린다.
     *
     * @return 표시한 월 정산. 그사이 확정했거나 이미 알렸으면 없다
     */
    public Optional<MonthlySettlement> markAlertedIfOverdue(
            String tenantId, LocalDate month, LocalDate today, OffsetDateTime alertedAt) {
        return jdbc.sql("UPDATE monthly_settlement SET ops_alerted_at = :alertedAt WHERE tenant_id = :tenantId"
                        + " AND settlement_month = :month AND " + OVERDUE + " RETURNING *")
                .param("tenantId", tenantId)
                .param("month", month)
                .param("today", today)
                .param("alertedAt", alertedAt)
                .query(row)
                .optional();
    }
}
