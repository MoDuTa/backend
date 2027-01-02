package com.moduta.mileage.application.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.mileage.application.port.StationTargetRejudgePort;
import com.moduta.mileage.application.port.WaitingEarnProcessorPort;
import com.moduta.mileage.application.rule.SeedInitialPayoutRule;
import com.moduta.mileage.domain.budget.BudgetStatus;
import com.moduta.mileage.domain.budget.MonthPlan;
import com.moduta.mileage.domain.budget.MonthPlanRepository;
import com.moduta.mileage.domain.budget.PlanStatus;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import com.moduta.mileage.domain.budget.TenantMonthId;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class BudgetAndAllocationIntegrationTest {

    private static final String BUDGETS_URL = "/central/mileage/budgets";
    private static final String ANNUAL_URL = "/central/mileage/annual-budgets";
    private static final String CENTRAL_MASTER_ID = "0193d4e7-1da0-7fa4-a501-000000000101";
    private static final String CENTRAL_GENERAL_ID = "0193d4e7-1da0-7fa4-a501-000000000102";
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyy-MM");

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    RunMonthlyBudgetAllocation runMonthlyBudgetAllocation;

    @Autowired
    MonthPlanRepository monthPlanRepository;

    @Autowired
    TenantMonthBudgetRepository tenantMonthBudgetRepository;

    @Autowired
    SeedInitialPayoutRule seedInitialPayoutRule;

    @MockitoSpyBean
    StationTargetRejudgePort stationTargetRejudgePort;

    @MockitoSpyBean
    WaitingEarnProcessorPort waitingEarnProcessorPort;

    @BeforeEach
    void setUp() {
        seedInitialPayoutRule.execute();
    }

    private static TrustedRequests centralMaster() {
        return TrustedRequests.fromGateway().user(UserRole.CENTRAL_MASTER, CENTRAL_MASTER_ID);
    }

    private static TrustedRequests centralGeneral() {
        return TrustedRequests.fromGateway().user(UserRole.CENTRAL_GENERAL, CENTRAL_GENERAL_ID);
    }

    private LocalDate currentMonth() {
        return databaseTime.now().atOffset(KST).toLocalDate().withDayOfMonth(1);
    }

    private void seedActiveTenant(String tenantId, int stationCount) {
        Instant monthStart = currentMonth().atStartOfDay().atOffset(KST).toInstant();
        seedActiveTenantAt(tenantId, stationCount, monthStart.minusSeconds(60));
    }

    private void seedActiveTenantAt(String tenantId, int stationCount, Instant appliedAt) {
        Instant now = databaseTime.now();
        jdbc.sql("""
                        INSERT INTO tenant_snapshot (tenant_id, current_status, is_earn_allowed, applied_no, applied_at, latest_change_no)
                        VALUES (:tid, 'ACTIVE', true, 1, :appliedAt, 1)
                        ON CONFLICT (tenant_id) DO NOTHING
                        """)
                .param("tid", tenantId)
                .param("appliedAt", Timestamp.from(appliedAt))
                .update();
        jdbc.sql("""
                        INSERT INTO tenant_policy (tenant_id, last_policy_seq, policy_id, model_version, forecast_at, valid_from, valid_to, station_count, received_at)
                        VALUES (:tid, 1, 'pol-1', 'v1', :now, :now, :validTo, :cnt, :now)
                        ON CONFLICT (tenant_id) DO NOTHING
                        """)
                .param("tid", tenantId)
                .param("now", Timestamp.from(now))
                .param("validTo", Timestamp.from(now.plusSeconds(600)))
                .param("cnt", stationCount)
                .update();
    }

    private void seedEndedTenant(String tenantId) {
        Instant now = databaseTime.now();
        jdbc.sql("""
                        INSERT INTO tenant_snapshot (tenant_id, current_status, is_earn_allowed, applied_no, applied_at, latest_change_no)
                        VALUES (:tid, 'ENDED', false, 2, :now, 2)
                        ON CONFLICT (tenant_id) DO NOTHING
                        """).param("tid", tenantId).param("now", Timestamp.from(now)).update();
    }

    private long seedAllocatedCurrentMonth(LocalDate month, String totalBudget) throws Exception {
        seedActiveTenant("001", 100);
        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"%s","changeReason":null,"expectedTotalBudget":null}
                                """.formatted(month.getYear(), totalBudget)))
                .andExpect(status().isOk());
        assertThat(runMonthlyBudgetAllocation.execute()).isEqualTo(1);
        return tenantMonthBudgetRepository
                .findById(new TenantMonthId(month, "001"))
                .orElseThrow()
                .getAllocated();
    }

    @Test
    @DisplayName("F-MIL-10 E1 & F-MIL-02 A4 총예산 미등록 시 NO_BUDGET과 알림을 1회만 기록하고, 최초 총예산 등록 시 월초 활성 지자체만 당월 배정한다")
    void handlesNoAnnualBudgetOnceAndAllocatesImmediatelyOnFirstRegister() throws Exception {
        LocalDate month = currentMonth();
        String monthStr = MONTH_FMT.format(month);
        Instant monthStart = month.atStartOfDay().atOffset(KST).toInstant();
        seedActiveTenant("001", 70);
        seedActiveTenant("002", 30);
        seedActiveTenantAt("005", 50, monthStart.plusSeconds(86_400));

        var outcomes = ConcurrentCalls.twice(() -> runMonthlyBudgetAllocation.execute());
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.error()).isNull();
            assertThat(o.value()).isEqualTo(0);
        });

        MonthPlan noBudgetPlan = monthPlanRepository.findById(month).orElseThrow();
        assertThat(noBudgetPlan.getPlanStatus()).isEqualTo(PlanStatus.NO_BUDGET);

        List<Map<String, Object>> outboxRows = jdbc.sql(
                        "SELECT event_type, topic, message_key, tenant_id, payload::text AS payload FROM outbox_event ORDER BY event_type ASC")
                .query()
                .listOfRows();
        assertThat(outboxRows).hasSize(2);

        Map<String, Object> opsAlert = outboxRows.get(0);
        assertThat(opsAlert.get("event_type")).isEqualTo("EV-COM-01");
        assertThat(opsAlert.get("topic")).isEqualTo("central.mileage.ops-alert-requested");
        assertThat(opsAlert.get("message_key")).isEqualTo("NO_ANNUAL_BUDGET:" + monthStr);
        assertThat(opsAlert.get("tenant_id")).isNull();
        JsonNode opsPayload = json.readTree(opsAlert.get("payload").toString());
        assertThat(opsPayload.path("alertType").asString()).isEqualTo("MIL_NO_ANNUAL_BUDGET");
        assertThat(opsPayload.path("target").asString()).isEqualTo("ROOT");
        assertThat(opsPayload.path("priority").asString()).isEqualTo("URGENT");
        assertThat(opsPayload.path("params").path("targetMonth").asString()).isEqualTo(monthStr);

        Map<String, Object> masterAlert = outboxRows.get(1);
        assertThat(masterAlert.get("event_type")).isEqualTo("EV-MIL-02");
        assertThat(masterAlert.get("topic")).isEqualTo("central.mileage.alert-requested");
        assertThat(masterAlert.get("message_key")).isEqualTo("ALLOCATION_FAILED:" + monthStr);
        assertThat(masterAlert.get("tenant_id")).isNull();
        JsonNode masterPayload = json.readTree(masterAlert.get("payload").toString());
        assertThat(masterPayload.path("alertType").asString()).isEqualTo("MIL_ALLOCATION_FAILED");
        assertThat(masterPayload.path("targetRoles").get(0).asString()).isEqualTo("CENTRAL_MASTER");
        assertThat(masterPayload.path("params").path("fiscalYear").asInt()).isEqualTo(month.getYear());

        // NO_BUDGET 상태에서는 API-MIL-04 조정 불가(F-MIL-02 E3)
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"100000","changeReason":null,"expectedAllocated":null}
                                """.formatted(monthStr)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_NOT_READY"));

        // 1분 보충 스케줄이 다시 돌아도 재알림하지 않음
        assertThat(runMonthlyBudgetAllocation.execute()).isEqualTo(0);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event")
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);

        // 최초 총예산 등록 → isAllocationStarted=true, 월초 활성(001, 002)만 배정되고 월중 활성(005)은 제외
        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"12000000","changeReason":"연초 총예산","expectedTotalBudget":null}
                                """.formatted(month.getYear())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fiscalYear").value(month.getYear()))
                .andExpect(jsonPath("$.data.totalBudget").value("12000000"))
                .andExpect(jsonPath("$.data.changeType").value("REGISTER"))
                .andExpect(jsonPath("$.data.isAllocationStarted").value(true));

        assertThat(monthPlanRepository.findById(month).orElseThrow().getPlanStatus())
                .isEqualTo(PlanStatus.PLANNED);
        assertThat(tenantMonthBudgetRepository.findById(new TenantMonthId(month, "001")))
                .isPresent();
        assertThat(tenantMonthBudgetRepository.findById(new TenantMonthId(month, "002")))
                .isPresent();
        assertThat(tenantMonthBudgetRepository.findById(new TenantMonthId(month, "005")))
                .isEmpty();

        verify(waitingEarnProcessorPort).processWaitingEarns("001", month);
        verify(waitingEarnProcessorPort).processWaitingEarns("002", month);
        verify(stationTargetRejudgePort).rejudgeTargetsOnBudgetResumed("001", month);
        verify(stationTargetRejudgePort).rejudgeTargetsOnBudgetResumed("002", month);
    }

    @Test
    @DisplayName("F-MIL-10 7단계 최초 배정액이 최소 지급 기준 미만이면 소진 중단으로 저장하고 EV-MIL-02를 1회 발행한다")
    void autoAllocationExhaustedOnInitialSavePublishesAlertOnce() throws Exception {
        LocalDate month = currentMonth();
        seedActiveTenant("001", 10);

        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"5","changeReason":null,"expectedTotalBudget":null}
                                """.formatted(month.getYear())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isAllocationStarted").value(false));

        var outcomes = ConcurrentCalls.twice(() -> runMonthlyBudgetAllocation.execute());
        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(outcomes.stream().mapToInt(ConcurrentCalls.Outcome::value).sum())
                .isEqualTo(1);

        TenantMonthBudget budget = tenantMonthBudgetRepository
                .findById(new TenantMonthId(month, "001"))
                .orElseThrow();
        assertThat(budget.getStatus()).isEqualTo(BudgetStatus.EXHAUSTED);
        assertThat(budget.getExhaustSeq()).isEqualTo(1);

        Long alertCount = jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-MIL-02'")
                .query(Long.class)
                .single();
        assertThat(alertCount).isEqualTo(1L);
    }

    @Test
    @DisplayName("F-MIL-02 A2·A3 API-MIL-04 감액 소진 중단 전환, 증액 재개, 달 중간 신규 활성 지자체 최초 배정을 처리한다")
    void adjustsBudgetWithExhaustResumeAndNewTenantFirstAllocation() throws Exception {
        LocalDate month = currentMonth();
        String monthStr = MONTH_FMT.format(month);
        long initialAllocated = seedAllocatedCurrentMonth(month, "12000000");

        jdbc.sql("UPDATE tenant_month_budget SET paid_total = 500000 WHERE target_month = :m AND tenant_id = '001'")
                .param("m", Date.valueOf(month))
                .update();

        // A2: 남은 예산 5P(< 10P) → EXHAUSTED + EV-MIL-02 + 대상 중단 포트 호출
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"500005","changeReason":"감액 테스트","expectedAllocated":"%d"}
                                """.formatted(monthStr, initialAllocated)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("EXHAUSTED"))
                .andExpect(jsonPath("$.data.allocType").value("ADJUSTED"))
                .andExpect(jsonPath("$.data.allocated").value("500005"));
        verify(stationTargetRejudgePort).stopTargetsOnBudgetExhausted("001", month, 1);

        // A3: 증액으로 NORMAL 복귀 + 재판정 포트 호출
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"600000","changeReason":"증액 재개","expectedAllocated":"500005"}
                                """.formatted(monthStr)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NORMAL"));
        verify(stationTargetRejudgePort, times(2)).rejudgeTargetsOnBudgetResumed("001", month);

        // 달 중간 신규 활성 지자체(계획 미포함) 최초 조정(expectedAllocated=null)
        seedActiveTenant("003", 10);
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"003","targetMonth":"%s","allocated":"100000","changeReason":"신규 지자체","expectedAllocated":null}
                                """.formatted(monthStr)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allocated").value("100000"))
                .andExpect(jsonPath("$.data.status").value("NORMAL"));
    }

    @Test
    @DisplayName("F-MIL-02 E1~E4 API-MIL-04 종료 지자체·비당월·음수·지급 미만·준비 전·미배정 초과 조정을 거절한다")
    void rejectsInvalidBudgetAdjustments() throws Exception {
        LocalDate month = currentMonth();
        String monthStr = MONTH_FMT.format(month);
        long initialAllocated = seedAllocatedCurrentMonth(month, "12000000");
        seedEndedTenant("009");

        jdbc.sql("UPDATE tenant_month_budget SET paid_total = 500000 WHERE target_month = :m AND tenant_id = '001'")
                .param("m", Date.valueOf(month))
                .update();

        // E1: 운영 종료 지자체
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"009","targetMonth":"%s","allocated":"10000","changeReason":null,"expectedAllocated":null}
                                """.formatted(monthStr)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_TENANT_ENDED"));

        // E2: 비당월·음수·지급액 미만
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"700000","changeReason":null,"expectedAllocated":"%d"}
                                """.formatted(MONTH_FMT.format(month.minusMonths(1)), initialAllocated)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_TARGET_MONTH_INVALID"));

        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"-1","changeReason":null,"expectedAllocated":"%d"}
                                """.formatted(monthStr, initialAllocated)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_AMOUNT_INVALID"));

        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"499999","changeReason":null,"expectedAllocated":"%d"}
                                """.formatted(monthStr, initialAllocated)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_BELOW_PAID"));

        // E3: 사본에 없는 지자체 & 계획에 있으나 is_saved=false인 지자체
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"008","targetMonth":"%s","allocated":"10000","changeReason":null,"expectedAllocated":null}
                                """.formatted(monthStr)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_NOT_READY"));

        seedActiveTenant("004", 20);
        jdbc.sql("""
                        INSERT INTO month_plan_tenant (target_month, tenant_id, planned_amount, station_count, potential_basis, is_estimated, is_saved)
                        VALUES (:m, '004', 50000, 20, 0, false, false)
                        """).param("m", Date.valueOf(month)).update();
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"004","targetMonth":"%s","allocated":"50000","changeReason":null,"expectedAllocated":null}
                                """.formatted(monthStr)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_NOT_READY"));

        // E4: 미배정 남은 예산 초과 증액
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"99999999","changeReason":null,"expectedAllocated":"%d"}
                                """.formatted(monthStr, initialAllocated)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_UNALLOCATED_EXCEEDED"));
    }

    @Test
    @DisplayName("F-MIL-02 API-MIL-04 같은 expectedAllocated로 동시 조정하면 1건만 성공하고 1건은 409 MIL_BUDGET_CHANGED로 거절한다")
    void handlesConcurrentBudgetAdjustments() throws Exception {
        LocalDate month = currentMonth();
        String monthStr = MONTH_FMT.format(month);
        long initialAllocated = seedAllocatedCurrentMonth(month, "12000000");

        String concurrentBody = """
                {"tenantId":"001","targetMonth":"%s","allocated":"700000","changeReason":"동시 조정","expectedAllocated":"%d"}
                """.formatted(monthStr, initialAllocated);
        var outcomes = ConcurrentCalls.twice(() -> mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(concurrentBody))
                .andReturn()
                .getResponse()
                .getStatus());

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(outcomes.stream().map(ConcurrentCalls.Outcome::value).toList())
                .containsExactlyInAnyOrder(200, 409);
    }

    @Test
    @DisplayName("F-MIL-02 A1·E2 API-MIL-03 예산 집행 현황 조회는 전국 합계·음수 사용 총액·소진율·이관 집계와 기간 오류를 검증한다")
    void getsBudgetOverviewWithValidation() throws Exception {
        LocalDate month = currentMonth();
        String monthStr = MONTH_FMT.format(month);
        seedAllocatedCurrentMonth(month, "12000000");

        jdbc.sql(
                        "UPDATE tenant_month_budget SET allocated = 700000, paid_total = 500000 WHERE target_month = :m AND tenant_id = '001'")
                .param("m", Date.valueOf(month))
                .update();
        jdbc.sql("INSERT INTO tenant_month_usage (target_month, tenant_id, used_total) VALUES (:m, '001', -5000)")
                .param("m", Date.valueOf(month))
                .update();
        jdbc.sql(
                        "INSERT INTO migration_tenant_total (tenant_id, migrated_total, expired_total) VALUES ('001', 5400000, 12000)")
                .update();
        // D-MIL-49: 전국 이관 미사용 잔액 합계(결제 보류 중인 이관분 포함, 적립 잔액 제외, tenantId 필터 무관)
        jdbc.sql("""
                        INSERT INTO mileage_account (user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn, withdrawn_at)
                        VALUES
                            ('u-mig-1', 900, 3000, 0, 1000, false, NULL),
                            ('u-mig-2', 0, 1200, 0, 1200, true, now()),
                            ('u-mig-3', 400, 0, 0, 0, false, NULL)
                        """).update();

        mvc.perform(get(BUDGETS_URL)
                        .param("fromMonth", monthStr)
                        .param("toMonth", monthStr)
                        .param("tenantId", "001")
                        .with(centralGeneral()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.annual.remainingBudget").value("11500000"))
                .andExpect(jsonPath("$.data.months[0].allocated").value("700000"))
                .andExpect(jsonPath("$.data.months[0].usedTotal").value("-5000"))
                .andExpect(jsonPath("$.data.months[0].tenants.length()").value(1))
                .andExpect(
                        jsonPath("$.data.months[0].tenants[0].exhaustionRate").value(71.4))
                .andExpect(jsonPath("$.data.migrationTotals[0].migratedTotal").value("5400000"))
                .andExpect(jsonPath("$.data.migrationTotals[0].expiredTotal").value("12000"))
                .andExpect(jsonPath("$.data.migratedUnusedTotal").value("4200"));

        mvc.perform(get(BUDGETS_URL)
                        .param("fromMonth", month.getYear() + "-12")
                        .param("toMonth", month.getYear() + "-01")
                        .with(centralMaster()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_PERIOD_INVALID"));

        mvc.perform(get(BUDGETS_URL)
                        .param("fromMonth", month.getYear() + "-12")
                        .param("toMonth", (month.getYear() + 1) + "-01")
                        .with(centralMaster()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_PERIOD_INVALID"));
    }

    @Test
    @DisplayName("F-MIL-02 A4·E2·E4 API-MIL-05 총예산 변경, 지난 연도·음수·감액 초과·동시 변경 충돌, 다음 연도 등록을 검증한다")
    void upsertsAnnualBudgetWithValidation() throws Exception {
        LocalDate month = currentMonth();
        seedAllocatedCurrentMonth(month, "12000000");

        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"1000","changeReason":null,"expectedTotalBudget":null}
                                """.formatted(month.getYear() - 1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_FISCAL_YEAR_INVALID"));

        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"-10","changeReason":null,"expectedTotalBudget":"12000000"}
                                """.formatted(month.getYear())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_AMOUNT_INVALID"));

        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"100","changeReason":null,"expectedTotalBudget":"12000000"}
                                """.formatted(month.getYear())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_UNALLOCATED_EXCEEDED"));

        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"15000000","changeReason":"추경 증액","expectedTotalBudget":"12000000"}
                                """.formatted(month.getYear())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changeType").value("CHANGE"))
                .andExpect(jsonPath("$.data.isAllocationStarted").value(false));

        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"16000000","changeReason":"충돌","expectedTotalBudget":"12000000"}
                                """.formatted(month.getYear())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_CHANGED"));

        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"50000000","changeReason":null,"expectedTotalBudget":null}
                                """.formatted(month.getYear() + 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unallocatedRemaining").doesNotExist())
                .andExpect(jsonPath("$.data.isAllocationStarted").value(false));
    }
}
