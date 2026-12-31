package com.moduta.settlement.domain.monthly;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** payment의 지자체 목록을 받아 월 정산을 모두 만든 정산월(ERD 3.8). 행이 없는 끝난 달은 목록부터 다시 봐야 한다. */
@Repository
@RequiredArgsConstructor
public class MonthlyTenantListRepository {

    private final JdbcClient jdbc;

    /** 이 달까지의 정산월 가운데 목록을 모두 저장하지 못한 달. 월 정산이 하나도 없는 달에서 실패해도 찾도록 늦어도 앞 달부터 본다. */
    public List<LocalDate> findUnsavedMonths(LocalDate lastMonth) {
        return jdbc.sql("""
                SELECT CAST(month AS date)
                FROM generate_series(
                    LEAST((SELECT min(settlement_month) FROM monthly_settlement),
                          CAST(:lastMonth AS date) - INTERVAL '1 month'),
                    CAST(:lastMonth AS date), INTERVAL '1 month') AS month
                WHERE NOT EXISTS (SELECT 1 FROM monthly_tenant_list WHERE settlement_month = CAST(month AS date))
                ORDER BY month
                """)
                .param("lastMonth", lastMonth)
                .query(LocalDate.class)
                .list();
    }

    public boolean isSaved(LocalDate month) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM monthly_tenant_list WHERE settlement_month = :month)")
                .param("month", month)
                .query(Boolean.class)
                .single();
    }

    /** 목록의 월 정산을 모두 커밋한 뒤에만 부른다. 다른 pod가 먼저 남겼으면 그대로 둔다. */
    public void markSaved(LocalDate month, OffsetDateTime savedAt) {
        jdbc.sql("""
                INSERT INTO monthly_tenant_list (settlement_month, saved_at) VALUES (:month, :savedAt)
                ON CONFLICT (settlement_month) DO NOTHING
                """).param("month", month).param("savedAt", savedAt).update();
    }
}
