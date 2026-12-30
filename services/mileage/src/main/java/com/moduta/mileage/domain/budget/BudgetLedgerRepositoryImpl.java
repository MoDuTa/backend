package com.moduta.mileage.domain.budget;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-MIL-02·10 예산 잠금, 집계, 자동 배정 계획 조회·조건부 갱신 구현. */
@Repository
@RequiredArgsConstructor
class BudgetLedgerRepositoryImpl implements BudgetLedgerRepository {

    private final EntityManager em;
    private final JdbcClient jdbc;

    @Override
    public AnnualBudget lockOrCreateAnnualBudget(int fiscalYear) {
        em.createNativeQuery(
                        "INSERT INTO annual_budget (fiscal_year) VALUES (:fy) ON CONFLICT (fiscal_year) DO NOTHING")
                .setParameter("fy", fiscalYear)
                .executeUpdate();
        AnnualBudget locked = em.find(AnnualBudget.class, fiscalYear, LockModeType.PESSIMISTIC_WRITE);
        if (locked == null) {
            throw new IllegalStateException("annual_budget row missing after insert for fiscalYear=" + fiscalYear);
        }
        return locked;
    }

    @Override
    public Optional<TenantMonthBudget> lockTenantMonthBudget(LocalDate targetMonth, String tenantId) {
        return Optional.ofNullable(em.find(
                TenantMonthBudget.class, new TenantMonthId(targetMonth, tenantId), LockModeType.PESSIMISTIC_WRITE));
    }

    @Override
    public long sumPaidTotalByFiscalYear(int fiscalYear) {
        LocalDate from = LocalDate.of(fiscalYear, 1, 1);
        LocalDate to = LocalDate.of(fiscalYear + 1, 1, 1);
        Long sum = jdbc.sql(
                        "SELECT COALESCE(SUM(paid_total), 0) FROM tenant_month_budget WHERE target_month >= :from AND target_month < :to")
                .param("from", Date.valueOf(from))
                .param("to", Date.valueOf(to))
                .query(Long.class)
                .single();
        return sum == null ? 0L : sum;
    }

    @Override
    public BudgetSnapshot readBudgetSnapshot(int fiscalYear, LocalDate currentMonth) {
        LocalDate from = LocalDate.of(fiscalYear, 1, 1);
        LocalDate to = LocalDate.of(fiscalYear + 1, 1, 1);
        return jdbc.sql("""
                        SELECT
                            (SELECT COALESCE(SUM(paid_total), 0)
                             FROM tenant_month_budget
                             WHERE target_month >= :from AND target_month < :to) AS year_paid_total,
                            (SELECT COALESCE(SUM(allocated - paid_total), 0)
                             FROM tenant_month_budget
                             WHERE target_month = :month) AS current_month_remaining,
                            (SELECT COALESCE(SUM(planned_amount), 0)
                             FROM month_plan_tenant
                             WHERE target_month = :month AND NOT is_saved) AS unsaved_planned_amount
                        """)
                .param("from", Date.valueOf(from))
                .param("to", Date.valueOf(to))
                .param("month", Date.valueOf(currentMonth))
                .query(BudgetLedgerRepositoryImpl::mapBudgetSnapshot)
                .single();
    }

    @Override
    public Optional<String> findTenantSnapshotStatus(String tenantId) {
        List<Optional<String>> rows = jdbc.sql("SELECT current_status FROM tenant_snapshot WHERE tenant_id = :tenantId")
                .param("tenantId", tenantId)
                .query(BudgetLedgerRepositoryImpl::mapOptionalString)
                .list();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        return rows.getFirst();
    }

    @Override
    public List<ActiveTenantStationCount> findActiveTenantsWithStationCount(Instant asOf) {
        return jdbc.sql("""
                        WITH hist AS (
                            SELECT DISTINCT ON (tenant_id) tenant_id, status
                            FROM tenant_status_history
                            WHERE applied_at <= :asOf
                            ORDER BY tenant_id, applied_no DESC
                        )
                        SELECT ts.tenant_id, COALESCE(tp.station_count, 0) AS station_count
                        FROM tenant_snapshot ts
                        LEFT JOIN hist h ON h.tenant_id = ts.tenant_id
                        LEFT JOIN tenant_policy tp ON tp.tenant_id = ts.tenant_id
                        WHERE (h.tenant_id IS NOT NULL AND h.status = 'ACTIVE')
                           OR (h.tenant_id IS NULL AND ts.current_status = 'ACTIVE' AND ts.applied_at <= :asOf)
                        ORDER BY ts.tenant_id ASC
                        """)
                .param("asOf", Timestamp.from(asOf))
                .query(BudgetLedgerRepositoryImpl::mapActiveTenant)
                .list();
    }

    @Override
    public List<PreviousMonthPotential> findPreviousMonthPlannedPotentials(LocalDate previousMonth) {
        return jdbc.sql("""
                        SELECT mpt.tenant_id, mpt.station_count, tmb.potential_total
                        FROM month_plan_tenant mpt
                        JOIN tenant_month_budget tmb
                          ON tmb.target_month = mpt.target_month
                         AND tmb.tenant_id = mpt.tenant_id
                        WHERE mpt.target_month = :prevMonth
                        ORDER BY mpt.tenant_id ASC
                        """)
                .param("prevMonth", Date.valueOf(previousMonth))
                .query(BudgetLedgerRepositoryImpl::mapPreviousPotential)
                .list();
    }

    @Override
    public boolean insertNoBudgetMonthPlanIfAbsent(LocalDate targetMonth, Instant now) {
        int inserted = jdbc.sql("""
                        INSERT INTO month_plan (target_month, fiscal_year, plan_status, no_budget_at)
                        VALUES (:month, :fy, 'NO_BUDGET', :now)
                        ON CONFLICT (target_month) DO NOTHING
                        """)
                .param("month", Date.valueOf(targetMonth))
                .param("fy", targetMonth.getYear())
                .param("now", Timestamp.from(now))
                .update();
        return inserted == 1;
    }

    @Override
    public List<UnsavedPlanTenant> findUnsavedPlanTenants(LocalDate targetMonth) {
        return jdbc.sql("""
                        SELECT tenant_id, planned_amount
                        FROM month_plan_tenant
                        WHERE target_month = :month AND NOT is_saved
                        ORDER BY tenant_id ASC
                        """)
                .param("month", Date.valueOf(targetMonth))
                .query(BudgetLedgerRepositoryImpl::mapUnsavedPlanTenant)
                .list();
    }

    @Override
    public boolean markPlanTenantSaved(LocalDate targetMonth, String tenantId, Instant now) {
        int updated = jdbc.sql("""
                        UPDATE month_plan_tenant
                        SET is_saved = true, saved_at = :now
                        WHERE target_month = :month AND tenant_id = :tenantId AND NOT is_saved
                        """)
                .param("now", Timestamp.from(now))
                .param("month", Date.valueOf(targetMonth))
                .param("tenantId", tenantId)
                .update();
        return updated == 1;
    }

    @Override
    public List<MonthPlan> findMonthPlansInRange(LocalDate fromMonth, LocalDate toMonth) {
        return em.createQuery(
                        "SELECT p FROM MonthPlan p WHERE p.targetMonth >= :from AND p.targetMonth <= :to ORDER BY p.targetMonth ASC",
                        MonthPlan.class)
                .setParameter("from", fromMonth)
                .setParameter("to", toMonth)
                .getResultList();
    }

    @Override
    public List<MonthPlanTenant> findPlanTenantsInRange(
            LocalDate fromMonth, LocalDate toMonth, @Nullable String tenantId) {
        String jpql = tenantId == null
                ? "SELECT t FROM MonthPlanTenant t WHERE t.id.targetMonth >= :from AND t.id.targetMonth <= :to ORDER BY t.id.targetMonth ASC, t.id.tenantId ASC"
                : "SELECT t FROM MonthPlanTenant t WHERE t.id.targetMonth >= :from AND t.id.targetMonth <= :to AND t.id.tenantId = :tenantId ORDER BY t.id.targetMonth ASC";
        TypedQuery<MonthPlanTenant> query = em.createQuery(jpql, MonthPlanTenant.class)
                .setParameter("from", fromMonth)
                .setParameter("to", toMonth);
        if (tenantId != null) {
            query.setParameter("tenantId", tenantId);
        }
        return query.getResultList();
    }

    @Override
    public List<TenantMonthBudget> findMonthBudgetsInRange(
            LocalDate fromMonth, LocalDate toMonth, @Nullable String tenantId) {
        String jpql = tenantId == null
                ? "SELECT b FROM TenantMonthBudget b WHERE b.id.targetMonth >= :from AND b.id.targetMonth <= :to ORDER BY b.id.targetMonth ASC, b.id.tenantId ASC"
                : "SELECT b FROM TenantMonthBudget b WHERE b.id.targetMonth >= :from AND b.id.targetMonth <= :to AND b.id.tenantId = :tenantId ORDER BY b.id.targetMonth ASC";
        TypedQuery<TenantMonthBudget> query = em.createQuery(jpql, TenantMonthBudget.class)
                .setParameter("from", fromMonth)
                .setParameter("to", toMonth);
        if (tenantId != null) {
            query.setParameter("tenantId", tenantId);
        }
        return query.getResultList();
    }

    @Override
    public List<TenantMonthUsageRow> findMonthUsagesInRange(
            LocalDate fromMonth, LocalDate toMonth, @Nullable String tenantId) {
        if (tenantId == null) {
            return jdbc.sql("""
                            SELECT target_month, tenant_id, used_total
                            FROM tenant_month_usage
                            WHERE target_month >= :from AND target_month <= :to
                            ORDER BY target_month ASC, tenant_id ASC
                            """)
                    .param("from", Date.valueOf(fromMonth))
                    .param("to", Date.valueOf(toMonth))
                    .query(BudgetLedgerRepositoryImpl::mapUsageRow)
                    .list();
        }
        return jdbc.sql("""
                        SELECT target_month, tenant_id, used_total
                        FROM tenant_month_usage
                        WHERE target_month >= :from AND target_month <= :to AND tenant_id = :tenantId
                        ORDER BY target_month ASC
                        """)
                .param("from", Date.valueOf(fromMonth))
                .param("to", Date.valueOf(toMonth))
                .param("tenantId", tenantId)
                .query(BudgetLedgerRepositoryImpl::mapUsageRow)
                .list();
    }

    @Override
    public List<MigrationTenantTotalRow> findMigrationTotals(@Nullable String tenantId) {
        if (tenantId == null) {
            return jdbc.sql("""
                            SELECT tenant_id, migrated_total, expired_total
                            FROM migration_tenant_total
                            ORDER BY tenant_id ASC
                            """)
                    .query(BudgetLedgerRepositoryImpl::mapMigrationTotal)
                    .list();
        }
        return jdbc.sql("""
                        SELECT tenant_id, migrated_total, expired_total
                        FROM migration_tenant_total
                        WHERE tenant_id = :tenantId
                        """)
                .param("tenantId", tenantId)
                .query(BudgetLedgerRepositoryImpl::mapMigrationTotal)
                .list();
    }

    @Override
    public long sumMigratedUnusedBalance() {
        Long sum = jdbc.sql("""
                        SELECT COALESCE(SUM(migrated_balance), 0)::bigint
                        FROM mileage_account
                        WHERE migrated_balance > 0
                        """).query(Long.class).single();
        return sum == null ? 0L : sum;
    }

    private static BudgetSnapshot mapBudgetSnapshot(ResultSet rs, int rowNum) throws SQLException {
        return new BudgetSnapshot(
                rs.getLong("year_paid_total"),
                rs.getLong("current_month_remaining"),
                rs.getLong("unsaved_planned_amount"));
    }

    private static Optional<String> mapOptionalString(ResultSet rs, int rowNum) throws SQLException {
        return Optional.ofNullable(rs.getString(1));
    }

    private static ActiveTenantStationCount mapActiveTenant(ResultSet rs, int rowNum) throws SQLException {
        return new ActiveTenantStationCount(rs.getString("tenant_id"), rs.getInt("station_count"));
    }

    private static PreviousMonthPotential mapPreviousPotential(ResultSet rs, int rowNum) throws SQLException {
        return new PreviousMonthPotential(
                rs.getString("tenant_id"), rs.getInt("station_count"), rs.getLong("potential_total"));
    }

    private static UnsavedPlanTenant mapUnsavedPlanTenant(ResultSet rs, int rowNum) throws SQLException {
        return new UnsavedPlanTenant(rs.getString("tenant_id"), rs.getLong("planned_amount"));
    }

    private static TenantMonthUsageRow mapUsageRow(ResultSet rs, int rowNum) throws SQLException {
        return new TenantMonthUsageRow(
                rs.getDate("target_month").toLocalDate(), rs.getString("tenant_id"), rs.getLong("used_total"));
    }

    private static MigrationTenantTotalRow mapMigrationTotal(ResultSet rs, int rowNum) throws SQLException {
        return new MigrationTenantTotalRow(
                rs.getString("tenant_id"), rs.getLong("migrated_total"), rs.getLong("expired_total"));
    }
}
