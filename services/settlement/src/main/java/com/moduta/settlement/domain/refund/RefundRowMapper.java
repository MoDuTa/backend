package com.moduta.settlement.domain.refund;

import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.SplitAmount;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.RowMapper;

/** 반영한 환불과 대기 환불의 행을 읽는다. 두 테이블의 컬럼 이름이 같다. */
class RefundRowMapper implements RowMapper<Refund> {

    @Override
    public Refund mapRow(ResultSet rs, int rowNumber) throws SQLException {
        return new Refund(
                rs.getString("refund_id"),
                rs.getString("payment_item_id"),
                rs.getString("payment_id"),
                rs.getString("tenant_id"),
                ItemType.valueOf(rs.getString("item_type")),
                rs.getObject("completed_at", OffsetDateTime.class),
                new SplitAmount(
                        rs.getInt("amount"), rs.getInt("card_cancel_amount"), rs.getInt("mileage_restore_amount")),
                RecordSource.valueOf(rs.getString("source")));
    }
}
