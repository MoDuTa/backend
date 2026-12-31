package com.moduta.settlement.domain.monthly;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

@RequiredArgsConstructor
class MonthlySettlementRowMapper implements RowMapper<MonthlySettlement> {

    private final JsonMapper json;

    @Override
    public MonthlySettlement mapRow(ResultSet rs, int rowNumber) throws SQLException {
        @Nullable String holdReason = rs.getString("hold_reason");
        @Nullable String holdDetail = rs.getString("hold_detail");
        return new MonthlySettlement(
                rs.getString("tenant_id"),
                rs.getObject("settlement_month", LocalDate.class),
                SettlementStatus.valueOf(rs.getString("status")),
                rs.getLong("revision"),
                toTotals(rs),
                rs.getInt("pending_refund_count"),
                holdReason == null ? null : HoldReason.valueOf(holdReason),
                rs.getObject("hold_started_at", OffsetDateTime.class),
                holdDetail == null ? null : json.readTree(holdDetail),
                rs.getObject("closed_at", OffsetDateTime.class));
    }

    /** 월 정산과 항목 종류별 합계는 합계 컬럼의 이름이 같다. */
    static MonthlyTotals toTotals(ResultSet rs) throws SQLException {
        return new MonthlyTotals(
                rs.getLong("collect_count"),
                rs.getLong("collect_amount"),
                rs.getLong("collect_card_amount"),
                rs.getLong("collect_mileage_amount"),
                rs.getLong("refund_count"),
                rs.getLong("refund_amount"),
                rs.getLong("refund_card_amount"),
                rs.getLong("refund_mileage_amount"));
    }
}
