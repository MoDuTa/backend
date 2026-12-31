package com.moduta.settlement.domain.monthly;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 빠진 지자체를 확인할 정산월과 월 정산을 모두 만든 시각(ERD 3.8). {@code saved_at}이 빈 달은 payment의 지자체 목록부터 다시 봐야 한다. */
@Repository
@RequiredArgsConstructor
public class MonthlyTenantListRepository {

    private final JdbcClient jdbc;

    /** 월 정산이 하나도 없는 달도 잊지 않도록 목록을 보기 전에 커밋한다. 가장 이른 월 정산의 달(늦어도 앞 달)부터 이 달까지 넣는다. */
    public void addMonthsUntil(LocalDate lastMonth) {
        jdbc.sql("""
                INSERT INTO monthly_tenant_list (settlement_month)
                SELECT CAST(month AS date)
                FROM generate_series(
                    LEAST((SELECT min(settlement_month) FROM monthly_settlement),
                          CAST(:lastMonth AS date) - INTERVAL '1 month'),
                    CAST(:lastMonth AS date), INTERVAL '1 month') AS month
                ORDER BY month
                ON CONFLICT (settlement_month) DO NOTHING
                """).param("lastMonth", lastMonth).update();
    }

    /** 이 달까지의 정산월 가운데 목록의 월 정산을 모두 만들지 못한 달 */
    public List<LocalDate> findUnsavedMonths(LocalDate lastMonth) {
        return jdbc.sql("""
                SELECT settlement_month FROM monthly_tenant_list
                WHERE saved_at IS NULL AND settlement_month <= :lastMonth
                ORDER BY settlement_month
                """)
                .param("lastMonth", lastMonth)
                .query(LocalDate.class)
                .list();
    }

    public boolean isSaved(LocalDate month) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM monthly_tenant_list WHERE settlement_month = :month AND saved_at IS NOT NULL)
                """).param("month", month).query(Boolean.class).single();
    }

    /** 목록의 월 정산을 모두 커밋한 뒤에만 부른다. 다른 pod가 먼저 남겼으면 그대로 둔다. */
    public void markSaved(LocalDate month, OffsetDateTime savedAt) {
        jdbc.sql("""
                INSERT INTO monthly_tenant_list AS list (settlement_month, saved_at) VALUES (:month, :savedAt)
                ON CONFLICT (settlement_month) DO UPDATE SET saved_at = EXCLUDED.saved_at WHERE list.saved_at IS NULL
                """).param("month", month).param("savedAt", savedAt).update();
    }
}
