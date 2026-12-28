package com.moduta.mileage.application.budget;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.mileage.application.rule.SeedInitialPayoutRule;
import com.moduta.mileage.domain.budget.MonthPlanRepository;
import com.moduta.mileage.domain.budget.PlanStatus;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import com.moduta.mileage.domain.budget.TenantMonthId;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@SpringBootTest
@Import(MonthlyAllocationRolloverIntegrationTest.MovableDbTimeConfig.class)
class MonthlyAllocationRolloverIntegrationTest {

    private static final MovableClock DB_CLOCK = MovableClock.at("2027-01-01T00:00:00");

    @TestConfiguration(proxyBeanMethods = false)
    static class MovableDbTimeConfig {

        @Bean
        @Primary
        DatabaseTime movableDatabaseTime() {
            return DB_CLOCK::instant;
        }
    }

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    RunMonthlyBudgetAllocation runMonthlyBudgetAllocation;

    @Autowired
    SavePlannedTenantBudgets savePlannedTenantBudgets;

    @Autowired
    MonthPlanRepository monthPlanRepository;

    @Autowired
    TenantMonthBudgetRepository tenantMonthBudgetRepository;

    @Autowired
    SeedInitialPayoutRule seedInitialPayoutRule;

    @BeforeEach
    void setUp() {
        DB_CLOCK.moveTo(ZonedDateTime.parse("2027-01-01T00:00:00+09:00"));
        seedInitialPayoutRule.execute();
    }

    private void insertTenantSnapshotAndPolicy(
            String tenantId, String currentStatus, Instant appliedAt, int stationCount) {
        boolean earnAllowed = "ACTIVE".equals(currentStatus);
        jdbc.sql("""
                        INSERT INTO tenant_snapshot (tenant_id, current_status, is_earn_allowed, applied_no, applied_at, latest_change_no)
                        VALUES (:tid, :status, :earn, 10, :appliedAt, 10)
                        ON CONFLICT (tenant_id) DO UPDATE
                        SET current_status = EXCLUDED.current_status,
                            is_earn_allowed = EXCLUDED.is_earn_allowed,
                            applied_at = EXCLUDED.applied_at
                        """)
                .param("tid", tenantId)
                .param("status", currentStatus)
                .param("earn", earnAllowed)
                .param("appliedAt", Timestamp.from(appliedAt))
                .update();
        jdbc.sql("""
                        INSERT INTO tenant_policy (tenant_id, last_policy_seq, policy_id, model_version, forecast_at, valid_from, valid_to, station_count, received_at)
                        VALUES (:tid, 1, 'pol-1', 'v1', :at, :at, :validTo, :cnt, :at)
                        ON CONFLICT (tenant_id) DO UPDATE
                        SET station_count = EXCLUDED.station_count
                        """)
                .param("tid", tenantId)
                .param("at", Timestamp.from(appliedAt))
                .param("validTo", Timestamp.from(appliedAt.plusSeconds(600)))
                .param("cnt", stationCount)
                .update();
    }

    private void insertStatusHistory(
            String tenantId, long appliedNo, Long prevAppliedNo, String status, Instant appliedAt) {
        jdbc.sql("""
                        INSERT INTO tenant_status_history (tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source)
                        VALUES (:tid, :no, :prev, :status, :earn, :at, 'EVENT')
                        """)
                .param("tid", tenantId)
                .param("no", appliedNo)
                .param("prev", prevAppliedNo)
                .param("status", status)
                .param("earn", "ACTIVE".equals(status))
                .param("at", Timestamp.from(appliedAt))
                .update();
    }

    private void insertAnnualBudget(int fiscalYear, long totalBudget, Instant registeredAt) {
        jdbc.sql("""
                        INSERT INTO annual_budget (fiscal_year, total_budget, expired_earned_total, registered_at)
                        VALUES (:fy, :total, 0, :at)
                        """)
                .param("fy", fiscalYear)
                .param("total", totalBudget)
                .param("at", Timestamp.from(registeredAt))
                .update();
    }

    @Test
    @DisplayName("F-MIL-10 3~7단계 두 번째 달 자동 배정은 적용 이력 기준 월초 자격과 지난달 잠재 지급액으로 정확히 계산한다")
    void allocatesSecondMonthUsingStatusHistoryAndPreviousMonthPotentials() {
        Instant jan1 = Instant.parse("2026-12-31T15:00:00Z"); // 2027-01-01 00:00 KST
        insertAnnualBudget(2027, 12_000_000L, jan1);
        insertTenantSnapshotAndPolicy("001", "ACTIVE", jan1.minusSeconds(3600), 70);
        insertTenantSnapshotAndPolicy("002", "ACTIVE", jan1.minusSeconds(3600), 30);

        // 1월 자동 배정 실행
        assertThat(runMonthlyBudgetAllocation.execute()).isEqualTo(2);

        // 1월 실적 반영: 001(지급 600,000P, 잠재 900,000P), 002(지급 100,000P, 잠재 100,000P)
        LocalDate jan = LocalDate.of(2027, 1, 1);
        jdbc.sql("""
                        UPDATE tenant_month_budget
                        SET paid_total = 600000, potential_total = 900000
                        WHERE target_month = :m AND tenant_id = '001'
                        """).param("m", Date.valueOf(jan)).update();
        jdbc.sql("""
                        UPDATE tenant_month_budget
                        SET paid_total = 100000, potential_total = 100000
                        WHERE target_month = :m AND tenant_id = '002'
                        """).param("m", Date.valueOf(jan)).update();

        // 2월 월초 자격 설정:
        // - 003: 1/15 활성(신규, 지난달 계획 없음 → 대여소당 평균으로 추정)
        // - 006: 2/1 00:00 정각 활성(포함)
        // - 004: 1/10 활성 → 1/31 중지 → 2/3 재개(현재 snapshot은 ACTIVE지만 2/1 00:00 이력은 PAUSED이므로 제외)
        Instant jan15 = ZonedDateTime.parse("2027-01-15T12:00:00+09:00").toInstant();
        Instant feb1Exact = ZonedDateTime.parse("2027-02-01T00:00:00+09:00").toInstant();
        Instant jan10 = ZonedDateTime.parse("2027-01-10T09:00:00+09:00").toInstant();
        Instant jan31 = ZonedDateTime.parse("2027-01-31T18:00:00+09:00").toInstant();
        Instant feb3 = ZonedDateTime.parse("2027-02-03T09:00:00+09:00").toInstant();

        insertTenantSnapshotAndPolicy("003", "ACTIVE", jan15, 20);
        insertTenantSnapshotAndPolicy("006", "ACTIVE", feb1Exact, 10);
        insertTenantSnapshotAndPolicy("004", "ACTIVE", feb3, 15);
        insertStatusHistory("004", 1L, null, "ACTIVE", jan10);
        insertStatusHistory("004", 2L, 1L, "PAUSED", jan31);
        insertStatusHistory("004", 3L, 2L, "ACTIVE", feb3);

        // 2월 4일 시점으로 이동 후 2월 자동 배정 실행
        DB_CLOCK.moveTo(ZonedDateTime.parse("2027-02-04T09:00:00+09:00"));
        assertThat(runMonthlyBudgetAllocation.execute()).isEqualTo(4);

        LocalDate feb = LocalDate.of(2027, 2, 1);
        assertThat(budgetOf(feb, "001").getAllocated()).isEqualTo(695_384L);
        assertThat(budgetOf(feb, "002").getAllocated()).isEqualTo(94_825L);
        assertThat(budgetOf(feb, "003").getAllocated()).isEqualTo(158_041L);
        assertThat(budgetOf(feb, "006").getAllocated()).isEqualTo(79_020L);
        assertThat(tenantMonthBudgetRepository.findById(new TenantMonthId(feb, "004")))
                .isEmpty();
    }

    @Test
    @DisplayName("F-MIL-10 잠금을 기다리는 동안 1월에서 2월로 넘어가면 1월 계획은 만들지 않고 2월 계획만 생성한다")
    void retriesOnNewMonthWhenMonthRollsOverWhileWaitingForAnnualBudgetLock() throws Exception {
        Instant jan1 = ZonedDateTime.parse("2027-01-01T00:00:00+09:00").toInstant();
        insertAnnualBudget(2027, 12_000_000L, jan1);
        insertTenantSnapshotAndPolicy("001", "ACTIVE", jan1.minusSeconds(3600), 10);

        DB_CLOCK.moveTo(ZonedDateTime.parse("2027-01-31T23:59:59+09:00"));

        CountDownLatch lockHeld = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> locker = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                jdbc.sql("SELECT fiscal_year FROM annual_budget WHERE fiscal_year = 2027 FOR UPDATE")
                        .query(Integer.class)
                        .single();
                lockHeld.countDown();
                try {
                    if (!releaseLock.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("lock release timed out");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));

            assertThat(lockHeld.await(5, TimeUnit.SECONDS)).isTrue();

            Future<Integer> worker = pool.submit(() -> runMonthlyBudgetAllocation.execute());
            // 워커가 1월 대상 월을 읽고 annual_budget 잠금에서 대기하도록 잠시 대기 후 시계를 2월 1일로 이동
            Thread.sleep(150);
            DB_CLOCK.moveTo(ZonedDateTime.parse("2027-02-01T00:00:01+09:00"));
            releaseLock.countDown();

            locker.get(5, TimeUnit.SECONDS);
            int saved = worker.get(5, TimeUnit.SECONDS);
            assertThat(saved).isEqualTo(1);
        }

        LocalDate jan = LocalDate.of(2027, 1, 1);
        LocalDate feb = LocalDate.of(2027, 2, 1);
        assertThat(monthPlanRepository.findById(jan)).isEmpty();
        assertThat(monthPlanRepository.findById(feb).orElseThrow().getPlanStatus())
                .isEqualTo(PlanStatus.PLANNED);
        assertThat(tenantMonthBudgetRepository.findById(new TenantMonthId(jan, "001")))
                .isEmpty();
        assertThat(tenantMonthBudgetRepository.findById(new TenantMonthId(feb, "001")))
                .isPresent();
    }

    @Test
    @DisplayName("F-MIL-10 SavePlannedTenantBudgets는 저장 직전 달이 이미 바뀌었으면 이전 달 미저장 계획을 건너뛴다")
    void skipsSavingPreviousMonthPlanAfterMonthRollover() {
        Instant jan1 = ZonedDateTime.parse("2027-01-01T00:00:00+09:00").toInstant();
        LocalDate jan = LocalDate.of(2027, 1, 1);
        insertAnnualBudget(2027, 12_000_000L, jan1);
        jdbc.sql("""
                        INSERT INTO month_plan (target_month, fiscal_year, plan_status, remaining_budget, remaining_months, national_limit, rule_id, planned_at)
                        VALUES (:m, 2027, 'PLANNED', 12000000, 12, 1000000, '01900000-0000-7000-8000-000000000001', :at)
                        """)
                .param("m", Date.valueOf(jan))
                .param("at", Timestamp.from(jan1))
                .update();
        jdbc.sql("""
                        INSERT INTO month_plan_tenant (target_month, tenant_id, planned_amount, station_count, potential_basis, is_estimated, is_saved)
                        VALUES (:m, '001', 1000000, 10, 0, false, false)
                        """).param("m", Date.valueOf(jan)).update();

        // 이미 2월로 넘어간 시점에서 1월 미저장 배정 저장 시도 → 0건(건너뜀)
        DB_CLOCK.moveTo(ZonedDateTime.parse("2027-02-01T00:00:01+09:00"));
        assertThat(savePlannedTenantBudgets.saveAllUnsaved(jan)).isEqualTo(0);
        assertThat(tenantMonthBudgetRepository.findById(new TenantMonthId(jan, "001")))
                .isEmpty();
    }

    private TenantMonthBudget budgetOf(LocalDate month, String tenantId) {
        return tenantMonthBudgetRepository
                .findById(new TenantMonthId(month, tenantId))
                .orElseThrow();
    }
}
