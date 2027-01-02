package com.moduta.settlement.domain.monthly;

import com.moduta.settlement.domain.ItemType;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** F-SET-01 지자체 정산 내역 조회와 F-SET-02 중앙 지자체별 월 정산 조회. 상태를 바꾸지 않고 읽기만 한다. */
@Repository
public class MonthlySettlementReadRepository {

    /** 목록과 합계가 어긋나지 않게 같은 조건을 쓴다. */
    private static final String FILTERED = """
              FROM monthly_settlement
             WHERE settlement_month BETWEEN :from AND :to
               AND (CAST(:tenantId AS text) IS NULL OR tenant_id = :tenantId)
               AND (CAST(:status AS text) IS NULL OR status = :status)
            """;

    private final JdbcClient jdbc;
    private final MonthlySettlementRowMapper row;

    public MonthlySettlementReadRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.row = new MonthlySettlementRowMapper(json);
    }

    /** 지자체·정산월의 항목 종류 하나의 합계 */
    public record ItemTotal(LocalDate settlementMonth, ItemType itemType, MonthlyTotals totals) {}

    /** 한 상태의 월 정산 건수와 순금액의 합계 */
    public record StatusTotal(
            SettlementStatus status, long count, long netCardAmount, long netMileageAmount, long settlementAmount) {}

    /** 한 지자체의 월 정산. 거래가 없던 달은 없다. */
    public List<MonthlySettlement> findAll(String tenantId, MonthRange range) {
        return filtered(
                        "SELECT *" + FILTERED + " ORDER BY settlement_month",
                        new MonthlySettlementFilter(range, tenantId, null))
                .query(row)
                .list();
    }

    /** 한 지자체의 항목 종류별 합계. 그 달에 없던 종류는 없다. */
    public List<ItemTotal> findItemTotals(String tenantId, MonthRange range) {
        return jdbc.sql("""
                SELECT * FROM monthly_item_total
                WHERE tenant_id = :tenantId AND settlement_month BETWEEN :from AND :to
                """)
                .param("tenantId", tenantId)
                .param("from", range.from())
                .param("to", range.to())
                .query((rs, number) -> new ItemTotal(
                        rs.getObject("settlement_month", LocalDate.class),
                        ItemType.valueOf(rs.getString("item_type")),
                        MonthlySettlementRowMapper.toTotals(rs)))
                .list();
    }

    /** 조건에 맞는 월 정산. 이른 달부터, 같은 달은 지자체 번호 순서다. */
    public List<MonthlySettlement> findPage(
            MonthlySettlementFilter filter, @Nullable MonthlySettlementPosition after, int limit) {
        return filtered("SELECT *" + FILTERED + """
                       AND (CAST(:afterMonth AS date) IS NULL
                            OR (settlement_month, tenant_id) > (CAST(:afterMonth AS date), :afterTenantId))
                     ORDER BY settlement_month, tenant_id
                     LIMIT :limit
                    """, filter)
                .param("afterMonth", after == null ? null : after.month())
                .param("afterTenantId", after == null ? null : after.tenantId())
                .param("limit", limit)
                .query(row)
                .list();
    }

    /** 조건에 맞는 월 정산의 상태별 합계. 없는 상태는 빠진다. */
    public Map<SettlementStatus, StatusTotal> sumByStatus(MonthlySettlementFilter filter) {
        Map<SettlementStatus, StatusTotal> totals = new HashMap<>();
        filtered("""
                        SELECT status, count(*) AS months, sum(collect_card_amount - refund_card_amount) AS net_card,
                               sum(collect_mileage_amount - refund_mileage_amount) AS net_mileage
                        """ + FILTERED + " GROUP BY status", filter)
                .query((rs, number) -> {
                    long netCard = rs.getLong("net_card");
                    long netMileage = rs.getLong("net_mileage");
                    return new StatusTotal(
                            SettlementStatus.valueOf(rs.getString("status")),
                            rs.getLong("months"),
                            netCard,
                            netMileage,
                            netCard + netMileage);
                })
                .list()
                .forEach(total -> totals.put(total.status(), total));
        return totals;
    }

    private JdbcClient.StatementSpec filtered(String sql, MonthlySettlementFilter filter) {
        SettlementStatus status = filter.status();
        return jdbc.sql(sql)
                .param("from", filter.range().from())
                .param("to", filter.range().to())
                .param("tenantId", filter.tenantId())
                .param("status", status == null ? null : status.name());
    }
}
