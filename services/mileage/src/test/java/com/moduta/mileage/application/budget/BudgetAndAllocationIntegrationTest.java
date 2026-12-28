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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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

    @BeforeEach
    void setUp() {
        seedInitialPayoutRule.execute();
    }

    @MockitoBean
    StationTargetRejudgePort stationTargetRejudgePort;

    @MockitoBean
    WaitingEarnProcessorPort waitingEarnProcessorPort;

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

    @Test
    @DisplayName("F-MIL-10 E1 & F-MIL-02 A4 총예산 미등록 시 NO_BUDGET과 알림을 1회만 기록하고, 최초 총예산 등록 시 당월 배정을 즉시 실행한다")
    void handlesNoAnnualBudgetOnceAndAllocatesImmediatelyOnFirstRegister() throws Exception {
        LocalDate month = currentMonth();
        String monthStr = MONTH_FMT.format(month);
        Instant monthStart = month.atStartOfDay().atOffset(KST).toInstant();
        seedActiveTenant("001", 70);
        seedActiveTenant("002", 30);
        // 월중(2일)에 처음 활성화된 지자체(005)는 당월 지연 자동 배정 대상에서 제외되어야 한다(F-MIL-10 3단계)
        seedActiveTenantAt("005", 50, monthStart.plusSeconds(86_400));

        // 1) 총예산 없이 2 pod가 동시에 자동 배정 실행 → NO_BUDGET 1행, EV-MIL-02 + EV-COM-01 각 1건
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

        // NO_BUDGET 상태에서 API-MIL-04 조정 시도는 409 MIL_BUDGET_NOT_READY (F-MIL-02 E3)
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

        // 2) 중앙 MASTER가 총예산 최초 등록(API-MIL-05) → isAllocationStarted=true, 당월 즉시 배정 및 후속 포트 호출
        String registerBody = """
                {"fiscalYear":%d,"totalBudget":"12000000","changeReason":"연초 총예산","expectedTotalBudget":null}
                """.formatted(month.getYear());
        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody))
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

        verify(waitingEarnProcessorPort).processWaitingEarns("001", month);
        verify(waitingEarnProcessorPort).processWaitingEarns("002", month);
        verify(stationTargetRejudgePort).rejudgeTargetsOnBudgetResumed("001", month);
        verify(stationTargetRejudgePort).rejudgeTargetsOnBudgetResumed("002", month);

        // 3) API-MIL-03 집행 현황 조회 확인
        mvc.perform(get(BUDGETS_URL)
                        .param("fromMonth", monthStr)
                        .param("toMonth", monthStr)
                        .with(centralGeneral()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.annual.totalBudget").value("12000000"))
                .andExpect(jsonPath("$.data.months[0].planStatus").value("PLANNED"))
                .andExpect(jsonPath("$.data.months[0].tenants.length()").value(2));
    }

    @Test
    @DisplayName("F-MIL-10 7단계 최초 배정액이 최소 지급 기준 미만이면 소진 중단으로 저장하고 EV-MIL-02를 1회 발행한다")
    void autoAllocationExhaustedOnInitialSavePublishesAlertOnce() throws Exception {
        LocalDate month = currentMonth();
        seedActiveTenant("001", 10);

        // 총예산 5P (minPayout=10 미만) 등록
        String registerBody = """
                {"fiscalYear":%d,"totalBudget":"5","changeReason":null,"expectedTotalBudget":null}
                """.formatted(month.getYear());
        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isAllocationStarted").value(false));

        // 2 pod 동시 자동 배정 실행 → 정확히 1건 저장, EXHAUSTED, exhaust_seq=1, EV-MIL-02 1건
        var outcomes = ConcurrentCalls.twice(() -> runMonthlyBudgetAllocation.execute());
        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        int totalSaved =
                outcomes.stream().mapToInt(ConcurrentCalls.Outcome::value).sum();
        assertThat(totalSaved).isEqualTo(1);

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
    @DisplayName("F-MIL-02 API-MIL-03·04·05 당월 조정(A2 소진 중단·A3 재개·신규 지자체 최초 배정), 이관 참고 지표, 예외(E1~E4)와 동시성을 검증한다")
    void adjustsTenantBudgetWithExhaustAndResumeAndValidatesAllErrors() throws Exception {
        LocalDate month = currentMonth();
        String monthStr = MONTH_FMT.format(month);
        seedActiveTenant("001", 100);
        seedEndedTenant("009");

        // 총예산 12,000,000P 등록 후 자동 배정 실행
        mvc.perform(put(ANNUAL_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"12000000","changeReason":null,"expectedTotalBudget":null}
                                """.formatted(month.getYear())))
                .andExpect(status().isOk());
        assertThat(runMonthlyBudgetAllocation.execute()).isEqualTo(1);

        TenantMonthBudget initial = tenantMonthBudgetRepository
                .findById(new TenantMonthId(month, "001"))
                .orElseThrow();
        long initialAllocated = initial.getAllocated();

        // 지급 누계 500,000P 및 사용 총액 -5,000P, 이관 집계 픽스처 삽입
        jdbc.sql("UPDATE tenant_month_budget SET paid_total = 500000 WHERE target_month = :m AND tenant_id = '001'")
                .param("m", Date.valueOf(month))
                .update();
        jdbc.sql("INSERT INTO tenant_month_usage (target_month, tenant_id, used_total) VALUES (:m, '001', -5000)")
                .param("m", Date.valueOf(month))
                .update();
        jdbc.sql(
                        "INSERT INTO migration_tenant_total (tenant_id, migrated_total, expired_total) VALUES ('001', 5400000, 12000)")
                .update();

        // 1) A2: 감액으로 남은 예산 5P(< minPayout 10P) → EXHAUSTED, exhaust_seq=1, EV-MIL-02 발행 + 대상 중단 포트 호출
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

        // 2) A3: 증액으로 남은 예산 100,000P → NORMAL 복귀 + 재판정 포트 호출
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"600000","changeReason":"증액 재개","expectedAllocated":"500005"}
                                """.formatted(monthStr)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NORMAL"));

        verify(stationTargetRejudgePort, times(2)).rejudgeTargetsOnBudgetResumed("001", month);

        // 3) 달 중간 신규 활성 지자체(003, 월 배정 계획에 없음)에 expectedAllocated=null로 최초 조정 성공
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

        // 4) E1: 운영 종료 지자체(009) → 409 MIL_TENANT_ENDED
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"009","targetMonth":"%s","allocated":"10000","changeReason":null,"expectedAllocated":null}
                                """.formatted(monthStr)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_TENANT_ENDED"));

        // 5) E2: 지급 총액(500,000) 미만 감액 → 409 MIL_BUDGET_BELOW_PAID
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"499999","changeReason":null,"expectedAllocated":"600000"}
                                """.formatted(monthStr)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_BELOW_PAID"));

        // 6) E3: 사본에 없는 지자체(008) → 409 MIL_BUDGET_NOT_READY
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"008","targetMonth":"%s","allocated":"10000","changeReason":null,"expectedAllocated":null}
                                """.formatted(monthStr)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_NOT_READY"));

        // 7) E4: 미배정 남은 예산 초과 증액 → 409 MIL_UNALLOCATED_EXCEEDED
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"99999999","changeReason":null,"expectedAllocated":"600000"}
                                """.formatted(monthStr)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIL_UNALLOCATED_EXCEEDED"));

        // 8) 동시 조정 경합(ConcurrentCalls.twice) → 1건 200, 1건 409 MIL_BUDGET_CHANGED
        String concurrentBody = """
                {"tenantId":"001","targetMonth":"%s","allocated":"700000","changeReason":"동시 조정","expectedAllocated":"600000"}
                """.formatted(monthStr);
        var adjustOutcomes = ConcurrentCalls.twice(() -> mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(concurrentBody))
                .andReturn()
                .getResponse()
                .getStatus());
        assertThat(adjustOutcomes.stream().map(ConcurrentCalls.Outcome::value).toList())
                .containsExactlyInAnyOrder(200, 409);

        // 9) API-MIL-03: 음수 사용 총액·이관 참고 지표·tenantId 필터·기간 역전 오류 검증
        mvc.perform(get(BUDGETS_URL)
                        .param("fromMonth", monthStr)
                        .param("toMonth", monthStr)
                        .param("tenantId", "001")
                        .with(centralMaster()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.months[0].allocated").value("800000"))
                .andExpect(jsonPath("$.data.months[0].usedTotal").value("-5000"))
                .andExpect(jsonPath("$.data.months[0].tenants.length()").value(1))
                .andExpect(
                        jsonPath("$.data.months[0].tenants[0].exhaustionRate").value(71.4))
                .andExpect(jsonPath("$.data.migrationTotals[0].migratedTotal").value("5400000"))
                .andExpect(jsonPath("$.data.migrationTotals[0].expiredTotal").value("12000"));

        mvc.perform(get(BUDGETS_URL)
                        .param("fromMonth", month.getYear() + "-12")
                        .param("toMonth", month.getYear() + "-01")
                        .with(centralMaster()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_PERIOD_INVALID"));

        // 10) API-MIL-03 교차 연도 거절 및 R-MIL-01 역할 거절(403 MIL_FORBIDDEN)
        mvc.perform(get(BUDGETS_URL)
                        .param("fromMonth", month.getYear() + "-12")
                        .param("toMonth", (month.getYear() + 1) + "-01")
                        .with(centralMaster()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_PERIOD_INVALID"));

        mvc.perform(get(BUDGETS_URL)
                        .param("fromMonth", monthStr)
                        .param("toMonth", monthStr)
                        .with(TrustedRequests.fromGateway()
                                .user(UserRole.CITIZEN, "0193d4e7-1da0-7fa4-a501-000000000301")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));

        mvc.perform(put(BUDGETS_URL)
                        .with(centralGeneral())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"700000","changeReason":null,"expectedAllocated":"700000"}
                                """.formatted(monthStr)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));

        mvc.perform(put(ANNUAL_URL)
                        .with(centralGeneral())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fiscalYear":%d,"totalBudget":"15000000","changeReason":null,"expectedTotalBudget":"12000000"}
                                """.formatted(month.getYear())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));

        // 11) API-MIL-04 E2(비당월·음수 금액) 및 E3(계획 미저장 is_saved=false) 검증
        String prevMonthStr = MONTH_FMT.format(month.minusMonths(1));
        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"700000","changeReason":null,"expectedAllocated":"700000"}
                                """.formatted(prevMonthStr)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_TARGET_MONTH_INVALID"));

        mvc.perform(put(BUDGETS_URL)
                        .with(centralMaster())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"001","targetMonth":"%s","allocated":"-1","changeReason":null,"expectedAllocated":"700000"}
                                """.formatted(monthStr)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_BUDGET_AMOUNT_INVALID"));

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

        // 12) API-MIL-05: 지난 회계연도·음수 금액·감액 초과·정상 CHANGE·동시 변경 충돌·다음 회계연도 등록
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
                                {"fiscalYear":%d,"totalBudget":"16000000","changeReason":"이전 값 충돌","expectedTotalBudget":"12000000"}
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
