package com.moduta.mileage.application.earn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.mileage.application.port.RegionalRentalPort;
import com.moduta.mileage.application.port.RegionalRentalPort.DailyRentalItem;
import com.moduta.mileage.application.port.RegionalRentalPort.DailyRentalsPage;
import com.moduta.mileage.application.port.RegionalRentalPort.FetchResult;
import com.moduta.mileage.application.port.TenantPort;
import com.moduta.mileage.application.port.TenantPort.TenantStatusSnapshot;
import com.moduta.mileage.application.rule.SeedInitialPayoutRule;
import com.moduta.mileage.domain.earn.EarnReconcileRepository;
import com.moduta.mileage.domain.earn.EarnReconcileRepository.EarnReconcileTenantRow;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class EarnReconcileIntegrationTest {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String USER_1 = "0193d4e7-1da0-7fa4-a501-000000000601";
    private static final String USER_2 = "0193d4e7-1da0-7fa4-a501-000000000602";
    private static final String ST_1 = "001-0193d4e7-1da0-7fa4-a501-000000006101";
    private static final String ST_2 = "001-0193d4e7-1da0-7fa4-a501-000000006102";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    SeedInitialPayoutRule seedInitialPayoutRule;

    @Autowired
    ProcessRideEndedEarn processRideEndedEarn;

    @Autowired
    ReconcileDailyEarns reconcileDailyEarns;

    @Autowired
    RecheckRecoveredEarns recheckRecoveredEarns;

    @Autowired
    EarnReconcileRepository earnReconcileRepository;

    @MockitoBean
    TenantPort tenantPort;

    @MockitoBean
    RegionalRentalPort regionalRentalPort;

    @BeforeEach
    void setUp() {
        seedInitialPayoutRule.execute();
    }

    private void seedActiveTenantWithBudgetAndTargets(
            String tenantId, Instant historyAppliedAt, Instant targetFrom, Instant targetTo) {
        LocalDate currentMonth = databaseTime.now().atOffset(KST).toLocalDate().withDayOfMonth(1);
        String ruleId = jdbc.sql("SELECT rule_id FROM payout_rule ORDER BY rule_id DESC LIMIT 1")
                .query(String.class)
                .single();

        jdbc.sql("""
                        INSERT INTO tenant_snapshot (
                            tenant_id, current_status, is_earn_allowed, applied_no, applied_at,
                            latest_change_no, verified_applied_no, is_history_gap, checked_at
                        )
                        VALUES (:tid, 'ACTIVE', true, 1, :appliedAt, 1, 1, false, :appliedAt)
                        """)
                .param("tid", tenantId)
                .param("appliedAt", Timestamp.from(historyAppliedAt))
                .update();
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES (:tid, 1, NULL, 'ACTIVE', true, :appliedAt, 'EVENT')
                        """)
                .param("tid", tenantId)
                .param("appliedAt", Timestamp.from(historyAppliedAt))
                .update();

        jdbc.sql("""
                        INSERT INTO tenant_month_budget (
                            target_month, tenant_id, alloc_type, allocated, paid_total,
                            potential_total, status, exhaust_seq
                        )
                        VALUES (:month, :tid, 'AUTO', 10000, 0, 0, 'NORMAL', 0)
                        """)
                .param("month", Date.valueOf(currentMonth))
                .param("tid", tenantId)
                .update();

        jdbc.sql("""
                        INSERT INTO station_target (
                            tenant_id, station_id, policy_id, policy_seq, model_version,
                            decide_cause, cause_no, rule_id,
                            ai_rent_amount, ai_return_amount, expected_rent, expected_return,
                            target_type, decided_at, valid_from, valid_to
                        )
                        VALUES
                            (:tid, :st1, 'pol-1', 1, 'v1', 'POLICY', 1, :ruleId, 100, 0, 100, 0, 'RENT', :fromTs, :fromTs, :toTs),
                            (:tid, :st2, 'pol-1', 1, 'v1', 'POLICY', 1, :ruleId, 0, 150, 0, 150, 'RETURN', :fromTs, :fromTs, :toTs)
                        """)
                .param("tid", tenantId)
                .param("st1", ST_1)
                .param("st2", ST_2)
                .param("ruleId", ruleId)
                .param("fromTs", Timestamp.from(targetFrom))
                .param("toTs", Timestamp.from(targetTo))
                .update();
    }

    @Test
    @DisplayName("F-MIL-12 기본 흐름: 누락 최초 종료·미처리 정정을 채워 적립하고 DONE·last_done_date를 저장한다")
    void reconcilesMissingFirstEndAndCorrectionIdempotently() {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        Instant yStart = yesterday.atTime(10, 0).toInstant(KST);
        Instant yEnd = yesterday.atTime(10, 20).toInstant(KST);
        seedActiveTenantWithBudgetAndTargets(
                "001", yStart.minusSeconds(3600), yStart.minusSeconds(60), yEnd.plusSeconds(300));

        // 1건은 도난(STOLEN)으로 최초 수신됨 → 정정 재전송(RETURNED)으로 적립돼야 함
        String corrRentalId = "001-rnt-corr-1";
        processRideEndedEarn.execute(new ProcessRideEndedEarn.Command(
                "001",
                yEnd,
                corrRentalId,
                USER_1,
                yStart,
                ST_1,
                yStart.plusSeconds(3600),
                yEnd,
                null,
                "STOLEN",
                false,
                false));

        String missingRentalId = "001-rnt-miss-1";
        DailyRentalItem existingFirstItem = new DailyRentalItem(
                corrRentalId,
                USER_1,
                yStart,
                ST_1,
                yStart.plusSeconds(3600),
                yEnd,
                null,
                "STOLEN",
                false,
                false,
                false);
        DailyRentalItem missingFirstItem = new DailyRentalItem(
                missingRentalId,
                USER_1,
                yStart,
                ST_1,
                yStart.plusSeconds(3600),
                yEnd,
                ST_2,
                "RETURNED",
                false,
                false,
                false);
        DailyRentalItem corrItem = new DailyRentalItem(
                corrRentalId,
                USER_1,
                yStart,
                ST_1,
                yStart.plusSeconds(3600),
                yEnd,
                ST_2,
                "RETURNED",
                false,
                false,
                true);

        when(tenantPort.fetchStatus("001"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        TenantStatus.ACTIVE, true, 1L, yStart.minusSeconds(3600), 1L, null, null, null, null)));
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("FIRST_END"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage(
                        "001", 2, false, null, List.of(existingFirstItem, missingFirstItem), null, 1000)));
        when(regionalRentalPort.fetchDailyRentals(eq("001"), eq("CORRECTED"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("001", 1, false, null, List.of(corrItem), null, 1000)));

        int succeeded = reconcileDailyEarns.execute();
        assertThat(succeeded).isEqualTo(1);

        // 누락 1건(100+150=250P) + 정정 1건(100+150=250P) = 500P 적립
        Long earnedBalance = jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :uid")
                .param("uid", USER_1)
                .query(Long.class)
                .single();
        assertThat(earnedBalance).isEqualTo(500L);

        String missingSource = jdbc.sql("SELECT source FROM rental_earn WHERE rental_id = :rid")
                .param("rid", missingRentalId)
                .query(String.class)
                .single();
        assertThat(missingSource).isEqualTo("RECONCILE");

        String dayStatus = jdbc.sql(
                        "SELECT status FROM earn_reconcile_day WHERE tenant_id = '001' AND target_date = :d")
                .param("d", Date.valueOf(yesterday))
                .query(String.class)
                .single();
        assertThat(dayStatus).isEqualTo("DONE");

        EarnReconcileTenantRow tenantRow =
                earnReconcileRepository.findTenant("001").orElseThrow();
        assertThat(tenantRow.status()).isEqualTo("ACTIVE");
        assertThat(tenantRow.lastDoneDate()).isEqualTo(yesterday);

        // 재실행 멱등성 확인: 잔액·알림 중복 증가 없음
        reconcileDailyEarns.execute();
        Long balanceAfterRerun = jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :uid")
                .param("uid", USER_1)
                .query(Long.class)
                .single();
        assertThat(balanceAfterRerun).isEqualTo(500L);
    }

    @Test
    @DisplayName("F-MIL-12 3단계 적용 이력 복구 대조: 누락 보완(SUPPLEMENTED)·과다 이상 건(OVERPAID)·2-pod 동시 실행 멱등성")
    void rechecksRecoveredHistorySupplementAndOverpaidConcurrently() throws Exception {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        Instant t10 = yesterday.atTime(10, 0).toInstant(KST);
        Instant t11 = yesterday.atTime(11, 0).toInstant(KST);
        Instant t12 = yesterday.atTime(12, 0).toInstant(KST);
        Instant t13 = yesterday.atTime(13, 0).toInstant(KST);

        seedActiveTenantWithBudgetAndTargets(
                "001", t10.minusSeconds(3600), t10.minusSeconds(3600), t13.plusSeconds(3600));

        // 1) R_SUPP: 초기에는 PAUSED(applied_no=3, t10)로 오판돼 0P(TENANT_STOPPED) 저장됨 → 이후 ACTIVE(applied_no=4, t10:30)로 복구
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES ('001', 3, 2, 'PAUSED', false, :t10, 'EVENT')
                        """).param("t10", Timestamp.from(t10)).update();

        String suppRentalId = "001-rnt-supp-1";
        processRideEndedEarn.execute(new ProcessRideEndedEarn.Command(
                "001",
                t11.plusSeconds(1200),
                suppRentalId,
                USER_1,
                t11,
                ST_1,
                t12,
                t11.plusSeconds(1200),
                ST_2,
                "RETURNED",
                false,
                false));
        assertThat(jdbc.sql("SELECT rent_zero_reason FROM rental_earn WHERE rental_id = :rid")
                        .param("rid", suppRentalId)
                        .query(String.class)
                        .single())
                .isEqualTo("TENANT_STOPPED");

        // 2) R_OVER: 초기에는 ACTIVE(applied_no=1)로 250P 지급됨 → 이후 t10 이전(applied_no=4) PAUSED가 복구돼 과다 지급
        String overRentalId = "001-rnt-over-1";
        processRideEndedEarn.execute(new ProcessRideEndedEarn.Command(
                "001",
                t10.minusSeconds(600),
                overRentalId,
                USER_2,
                t10.minusSeconds(1800),
                ST_1,
                t10,
                t10.minusSeconds(600),
                ST_2,
                "RETURNED",
                false,
                false));
        assertThat(jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :uid")
                        .param("uid", USER_2)
                        .query(Long.class)
                        .single())
                .isEqualTo(250L);

        // 적용 이력 복구(단조 증가 applied_no/applied_at):
        // - applied_no=2: t10-2000초부터 PAUSED (overRentalId 구간을 PAUSED로 복구)
        // - applied_no=4: t10+30분부터 ACTIVE (suppRentalId 구간을 ACTIVE로 복구)
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES
                            ('001', 2, 1, 'PAUSED', false, :tOver, 'LOOKUP'),
                            ('001', 4, 3, 'ACTIVE', true, :t1030, 'LOOKUP')
                        """)
                .param("tOver", Timestamp.from(t10.minusSeconds(2000)))
                .param("t1030", Timestamp.from(t10.plusSeconds(1800)))
                .update();

        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        long potentialBefore = jdbc.sql(
                        "SELECT potential_total FROM tenant_month_budget WHERE target_month = :m AND tenant_id = '001'")
                .param("m", Date.valueOf(currentMonth))
                .query(Long.class)
                .single();

        // 2-pod 동시 실행으로 보완·과다 지급 멱등성 검증
        ConcurrentCalls.together(
                () -> recheckRecoveredEarns.execute("001"), () -> recheckRecoveredEarns.execute("001"));

        // suppRentalId: RENT 100 + RETURN 150 = 250P 보완 적립, potential_total 미가산, EV-MIL-02 1건
        assertThat(jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :uid")
                        .param("uid", USER_1)
                        .query(Long.class)
                        .single())
                .isEqualTo(250L);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM earn_recheck WHERE rental_id = :rid AND result = 'SUPPLEMENTED'")
                        .param("rid", suppRentalId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM mileage_ledger WHERE rental_id = :rid AND recheck_applied_no = 4")
                        .param("rid", suppRentalId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(jdbc.sql(
                                "SELECT potential_total FROM tenant_month_budget WHERE target_month = :m AND tenant_id = '001'")
                        .param("m", Date.valueOf(currentMonth))
                        .query(Long.class)
                        .single())
                .isEqualTo(potentialBefore);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-MIL-02' AND message_key = :uid")
                        .param("uid", USER_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        // overRentalId: OVERPAID(TENANT_STOPPED) 2건(RENT/RETURN), 잔액 250P 자동 차감 없음
        assertThat(jdbc.sql(
                                "SELECT COUNT(*) FROM earn_recheck WHERE rental_id = :rid AND result = 'OVERPAID' AND anomaly_reason = 'TENANT_STOPPED'")
                        .param("rid", overRentalId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :uid")
                        .param("uid", USER_2)
                        .query(Long.class)
                        .single())
                .isEqualTo(250L);
    }

    @Test
    @DisplayName("F-MIL-12 4단계·API-MIL-15: 대조 마감 시 CLOSED 전환 후 COMPLETED 응답, 권한·입력·사본 없음 오류 검증")
    void closesTenantAndServesApiMil15() throws Exception {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        seedActiveTenantWithBudgetAndTargets("001", now.minusSeconds(86400 * 3L), now.minusSeconds(86400), now);

        when(tenantPort.fetchStatus("001"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        TenantStatus.ENDED, false, 2L, now.minusSeconds(3600), 2L, null, null, null, null)));
        when(tenantPort.fetchStatusHistories(eq("001"), any()))
                .thenReturn(Optional.of(new TenantPort.TenantHistoryPage(
                        List.of(new TenantPort.TenantHistoryItem(
                                2L, 1L, TenantStatus.ENDED, false, now.minusSeconds(3600))),
                        true,
                        null,
                        null)));
        when(regionalRentalPort.fetchDailyRentals(eq("001"), anyString(), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("001", 0, true, yesterday, List.of(), null, 1000)));

        reconcileDailyEarns.execute();

        // API-MIL-15: CLOSED -> COMPLETED, isCompleted = true
        mvc.perform(get("/internal/mileage/recon-scopes/001").with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.isCompleted").value(true))
                .andExpect(jsonPath("$.data.scopeStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.data.closingDate").value(yesterday.toString()))
                .andExpect(jsonPath("$.data.lastDoneDate").value(yesterday.toString()))
                .andExpect(jsonPath("$.data.pendingCount").value(0))
                .andExpect(jsonPath("$.data.noResponseDays").value(0))
                .andExpect(jsonPath("$.data.closedAt").isNotEmpty());

        // 403 MIL_FORBIDDEN: tenant 이외 호출자 거절
        mvc.perform(get("/internal/mileage/recon-scopes/001").with(TrustedRequests.fromService(ServiceModule.PAYMENT)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MIL_FORBIDDEN"));

        // 400 MIL_INVALID_REQUEST: 지자체 번호 형식 오류
        mvc.perform(get("/internal/mileage/recon-scopes/12").with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MIL_INVALID_REQUEST"));

        // 404 MIL_TENANT_NOT_FOUND: 사본 없음
        mvc.perform(get("/internal/mileage/recon-scopes/999").with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MIL_TENANT_NOT_FOUND"));
    }

    @Test
    @DisplayName("F-MIL-12 E1·E2: 7일 연속 무응답 운영 종료 지자체는 EXCLUDED 전환·EV-COM-01 1회 발행, API-MIL-15는 NO_RESPONSE")
    void excludesEndedTenantAfter7NoResponseDaysAndPublishesOpsAlert() throws Exception {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        seedActiveTenantWithBudgetAndTargets("002", now.minusSeconds(86400 * 10L), now.minusSeconds(86400), now);
        jdbc.sql("UPDATE tenant_snapshot SET current_status = 'ENDED', is_earn_allowed = false WHERE tenant_id = '002'")
                .update();

        // 이미 6일 연속 무응답(어제까지) 상태를 시드
        jdbc.sql("""
                        INSERT INTO earn_reconcile_tenant (
                            tenant_id, status, no_response_days, last_no_response_date
                        )
                        VALUES ('002', 'ACTIVE', 6, :yesterday)
                        """).param("yesterday", Date.valueOf(yesterday)).update();

        when(tenantPort.fetchStatus("002")).thenReturn(Optional.empty());
        when(regionalRentalPort.fetchDailyRentals(eq("002"), anyString(), any(), any(), anyInt()))
                .thenReturn(FetchResult.unavailable());

        reconcileDailyEarns.execute();

        EarnReconcileTenantRow excluded =
                earnReconcileRepository.findTenant("002").orElseThrow();
        assertThat(excluded.status()).isEqualTo("EXCLUDED");
        assertThat(excluded.noResponseDays()).isEqualTo(7);
        assertThat(excluded.closeDate()).isNull();
        assertThat(excluded.closedAt()).isNotNull();

        Integer opsAlerts = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM outbox_event
                        WHERE event_type = 'EV-COM-01'
                          AND message_key = 'EARN_RECONCILE_EXCLUDED:002'
                        """).query(Integer.class).single();
        assertThat(opsAlerts).isEqualTo(1);

        // API-MIL-15: EXCLUDED -> NO_RESPONSE, isCompleted = false
        mvc.perform(get("/internal/mileage/recon-scopes/002").with(TrustedRequests.fromService(ServiceModule.TENANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isCompleted").value(false))
                .andExpect(jsonPath("$.data.scopeStatus").value("NO_RESPONSE"))
                .andExpect(jsonPath("$.data.noResponseDays").value(7));
    }

    @Test
    @DisplayName("F-MIL-12 누락일 백필 및 E1 중간 페이지 실패: 직전 대조일 이후 누락일을 채우고 실패한 날짜는 PENDING 유지")
    void backfillsMissedDaysAndKeepsPartialPagePending() {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        LocalDate twoDaysAgo = yesterday.minusDays(1);
        LocalDate threeDaysAgo = yesterday.minusDays(2);
        seedActiveTenantWithBudgetAndTargets("003", now.minusSeconds(86400 * 5L), now.minusSeconds(86400 * 4L), now);

        // 3일 전까지 DONE 상태 시드 → 2일 전과 어제 2일이 백필 대상
        jdbc.sql("INSERT INTO earn_reconcile_tenant (tenant_id, status, last_done_date) VALUES ('003', 'ACTIVE', :d3)")
                .param("d3", Date.valueOf(threeDaysAgo))
                .update();
        jdbc.sql("""
                        INSERT INTO earn_reconcile_day (
                            tenant_id, target_date, status, first_count, first_local_count,
                            correction_count, correction_local_count, filled_count, is_history_checked, completed_at
                        )
                        VALUES ('003', :d3, 'DONE', 0, 0, 0, 0, 0, true, :nowTs)
                        """)
                .param("d3", Date.valueOf(threeDaysAgo))
                .param("nowTs", Timestamp.from(now.minusSeconds(86400 * 2L)))
                .update();

        when(tenantPort.fetchStatus("003"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        TenantStatus.ACTIVE, true, 1L, now.minusSeconds(86400 * 5L), 1L, null, null, null, null)));
        // 2일 전은 정상 완료(0건)
        when(regionalRentalPort.fetchDailyRentals(eq("003"), anyString(), eq(twoDaysAgo), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("003", 0, false, null, List.of(), null, 1000)));
        // 어제는 1페이지에 nextCursor가 있으나 2페이지 호출 실패
        Instant yStart = yesterday.atTime(9, 0).toInstant(KST);
        Instant yEnd = yesterday.atTime(9, 15).toInstant(KST);
        DailyRentalItem page1Item = new DailyRentalItem(
                "003-rnt-p1",
                USER_1,
                yStart,
                ST_1,
                yStart.plusSeconds(3600),
                yEnd,
                ST_2,
                "RETURNED",
                false,
                false,
                false);
        when(regionalRentalPort.fetchDailyRentals(eq("003"), eq("FIRST_END"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(
                        new DailyRentalsPage("003", 2, false, null, List.of(page1Item), "cursor-p2", 1000)));
        when(regionalRentalPort.fetchDailyRentals(eq("003"), eq("FIRST_END"), eq(yesterday), eq("cursor-p2"), anyInt()))
                .thenReturn(FetchResult.unavailable());
        when(regionalRentalPort.fetchDailyRentals(eq("003"), eq("CORRECTED"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("003", 0, false, null, List.of(), null, 1000)));

        reconcileDailyEarns.execute();

        assertThat(jdbc.sql("SELECT status FROM earn_reconcile_day WHERE tenant_id = '003' AND target_date = :d")
                        .param("d", Date.valueOf(twoDaysAgo))
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("SELECT status FROM earn_reconcile_day WHERE tenant_id = '003' AND target_date = :d")
                        .param("d", Date.valueOf(yesterday))
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT filled_count FROM earn_reconcile_day WHERE tenant_id = '003' AND target_date = :d")
                        .param("d", Date.valueOf(yesterday))
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        // 연속 완료일은 PENDING 전날인 twoDaysAgo까지만 전진
        assertThat(earnReconcileRepository.findTenant("003").orElseThrow().lastDoneDate())
                .isEqualTo(twoDaysAgo);
    }

    @Test
    @DisplayName("F-MIL-12 E1 날짜 단위 실패: 특정 날짜 400·계약 오류(FAILED)는 그 날짜만 PENDING 유지하고 이후 날짜를 계속 대조한다")
    void continuesNextDateWhenSingleDateFails() {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        LocalDate twoDaysAgo = yesterday.minusDays(1);
        LocalDate threeDaysAgo = yesterday.minusDays(2);
        Instant yStart = yesterday.atTime(10, 0).toInstant(KST);
        Instant yEnd = yesterday.atTime(10, 20).toInstant(KST);
        seedActiveTenantWithBudgetAndTargets(
                "004", now.minusSeconds(86400 * 5L), yStart.minusSeconds(60), yEnd.plusSeconds(300));

        jdbc.sql("INSERT INTO earn_reconcile_tenant (tenant_id, status, last_done_date) VALUES ('004', 'ACTIVE', :d3)")
                .param("d3", Date.valueOf(threeDaysAgo))
                .update();
        jdbc.sql("""
                        INSERT INTO earn_reconcile_day (
                            tenant_id, target_date, status, first_count, first_local_count,
                            correction_count, correction_local_count, filled_count, is_history_checked, completed_at
                        )
                        VALUES ('004', :d3, 'DONE', 0, 0, 0, 0, 0, true, :nowTs)
                        """)
                .param("d3", Date.valueOf(threeDaysAgo))
                .param("nowTs", Timestamp.from(now.minusSeconds(86400 * 2L)))
                .update();

        when(tenantPort.fetchStatus("004"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        TenantStatus.ACTIVE, true, 1L, now.minusSeconds(86400 * 5L), 1L, null, null, null, null)));
        // 2일 전만 FAILED(400·형식 오류)
        when(regionalRentalPort.fetchDailyRentals(eq("004"), anyString(), eq(twoDaysAgo), isNull(), anyInt()))
                .thenReturn(FetchResult.failed());
        // 어제는 정상 응답 + 누락 1건 존재
        DailyRentalItem item = new DailyRentalItem(
                "004-rnt-y1",
                USER_1,
                yStart,
                ST_1,
                yStart.plusSeconds(3600),
                yEnd,
                ST_2,
                "RETURNED",
                false,
                false,
                false);
        when(regionalRentalPort.fetchDailyRentals(eq("004"), eq("FIRST_END"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("004", 1, false, null, List.of(item), null, 1000)));
        when(regionalRentalPort.fetchDailyRentals(eq("004"), eq("CORRECTED"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("004", 0, false, null, List.of(), null, 1000)));

        reconcileDailyEarns.execute();

        assertThat(jdbc.sql("SELECT status FROM earn_reconcile_day WHERE tenant_id = '004' AND target_date = :d")
                        .param("d", Date.valueOf(twoDaysAgo))
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT status FROM earn_reconcile_day WHERE tenant_id = '004' AND target_date = :d")
                        .param("d", Date.valueOf(yesterday))
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :uid")
                        .param("uid", USER_1)
                        .query(Long.class)
                        .single())
                .isEqualTo(250L);
        assertThat(earnReconcileRepository.findTenant("004").orElseThrow().noResponseDays())
                .isEqualTo(0);
    }

    @Test
    @DisplayName("F-MIL-12 1단계·4단계: tenant 무응답(checked_at 미갱신)이면 rental 마감 표시가 와도 DONE·CLOSED로 마감하지 않는다")
    void doesNotCloseWhenTenantUnresponsive() {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        // checked_at을 이틀 전(어제 종료 전)으로 시드
        Instant twoDaysAgoTs = now.minusSeconds(86400 * 2L);
        seedActiveTenantWithBudgetAndTargets("005", twoDaysAgoTs, twoDaysAgoTs, now);

        when(tenantPort.fetchStatus("005")).thenReturn(Optional.empty());
        when(regionalRentalPort.fetchDailyRentals(eq("005"), anyString(), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("005", 0, true, yesterday, List.of(), null, 1000)));

        reconcileDailyEarns.execute();

        assertThat(jdbc.sql("SELECT status FROM earn_reconcile_day WHERE tenant_id = '005' AND target_date = :d")
                        .param("d", Date.valueOf(yesterday))
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
        assertThat(jdbc.sql(
                                "SELECT is_history_checked FROM earn_reconcile_day WHERE tenant_id = '005' AND target_date = :d")
                        .param("d", Date.valueOf(yesterday))
                        .query(Boolean.class)
                        .single())
                .isFalse();
        assertThat(earnReconcileRepository.findTenant("005").orElseThrow().status())
                .isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("F-MIL-12 3단계 D-MIL-03 보완 적립: 예산 부족 LIMITED, 한도 0P LIMITED, 한도 일부 보완, 배정 저장 전 보류")
    void enforcesDMil03BudgetLimitsAndDefersAllocationPendingOnRecheck() {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        Instant t10 = yesterday.atTime(10, 0).toInstant(KST);
        Instant t11 = yesterday.atTime(11, 0).toInstant(KST);
        Instant t12 = yesterday.atTime(12, 0).toInstant(KST);

        seedActiveTenantWithBudgetAndTargets(
                "006", t10.minusSeconds(3600), t10.minusSeconds(3600), t12.plusSeconds(3600));
        // ST_1만 100P 대상(ST_2는 0P로 정리해 RENT 100P 단일 케이스를 명확히 검증)
        jdbc.sql("DELETE FROM station_target WHERE tenant_id = '006' AND station_id = :st2")
                .param("st2", ST_2)
                .update();

        // 초기 PAUSED(applied_no=2) 상태로 오판된 4건 생성
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES ('006', 2, 1, 'PAUSED', false, :t10, 'EVENT')
                        """).param("t10", Timestamp.from(t10)).update();

        String uBudgetShort = "0193d4e7-1da0-7fa4-a501-000000000701";
        String uLimitZero = "0193d4e7-1da0-7fa4-a501-000000000702";
        String uPartial = "0193d4e7-1da0-7fa4-a501-000000000703";
        String uPendingAlloc = "0193d4e7-1da0-7fa4-a501-000000000704";

        for (String[] pair : new String[][] {
            {"006-rnt-bshort", uBudgetShort},
            {"006-rnt-lzero", uLimitZero},
            {"006-rnt-partial", uPartial}
        }) {
            processRideEndedEarn.execute(new ProcessRideEndedEarn.Command(
                    "006",
                    t11.plusSeconds(600),
                    pair[0],
                    pair[1],
                    t11,
                    ST_1,
                    t12,
                    t11.plusSeconds(600),
                    ST_2,
                    "RETURNED",
                    false,
                    false));
        }

        // uBudgetShort: 하루 누적 550P (남은 한도 50P), 예산 80P (< AI 100P) → D-MIL-03 기준 0P(LIMITED)
        jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, entry_type, tenant_id, amount, earned_delta, migrated_delta,
                            occurred_at, rental_id, earn_side, station_id, limit_date
                        )
                        VALUES
                            ('ent-bshort-1', :u1, 'EARN', '006', 550, 550, 0, :ts, '006-prior-1', 'RENT', :st1, :ld),
                            ('ent-lzero-1', :u2, 'EARN', '006', 600, 600, 0, :ts, '006-prior-2', 'RENT', :st1, :ld),
                            ('ent-partial-1', :u3, 'EARN', '006', 550, 550, 0, :ts, '006-prior-3', 'RENT', :st1, :ld)
                        """)
                .param("u1", uBudgetShort)
                .param("u2", uLimitZero)
                .param("u3", uPartial)
                .param("ts", Timestamp.from(t10))
                .param("st1", ST_1)
                .param("ld", Date.valueOf(yesterday))
                .update();

        // 이력 복구: applied_no=3 ACTIVE
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES ('006', 3, 2, 'ACTIVE', true, :t1030, 'LOOKUP')
                        """).param("t1030", Timestamp.from(t10.plusSeconds(1800))).update();

        // 1) 예산 80P (< AI 100P)로 설정 후 uBudgetShort만 먼저 테스트하기 위해 uPartial은 잠시 제외하고 실행
        jdbc.sql(
                        "UPDATE tenant_month_budget SET allocated = 80, paid_total = 0 WHERE target_month = :m AND tenant_id = '006'")
                .param("m", Date.valueOf(currentMonth))
                .update();
        // uPartial은 나중에 테스트할 수 있도록 rental_earn 상태를 일단 보류하지 않고, 3건 중 uBudgetShort·uLimitZero 검증
        // (uPartial도 예산 80P < 100P라 LIMITED가 되므로 uPartial은 예산 200P로 올린 뒤 별도 건으로 검증)
        jdbc.sql("DELETE FROM rental_earn WHERE rental_id = '006-rnt-partial'").update();

        recheckRecoveredEarns.execute("006");

        // uBudgetShort: 남은 한도 50P <= 남은 예산 80P이지만 AI 산정액 100P > 80P이므로 D-MIL-03에 따라 LIMITED(0P)
        assertThat(jdbc.sql("SELECT result FROM earn_recheck WHERE rental_id = '006-rnt-bshort' AND earn_side = 'RENT'")
                        .query(String.class)
                        .single())
                .isEqualTo("LIMITED");
        // uLimitZero: 일 한도 600P 이미 소진 → LIMITED(0P)
        assertThat(jdbc.sql("SELECT result FROM earn_recheck WHERE rental_id = '006-rnt-lzero' AND earn_side = 'RENT'")
                        .query(String.class)
                        .single())
                .isEqualTo("LIMITED");

        // 2) 남은 예산 200P (>= AI 100P), uPartial 남은 일 한도 50P → 50P 일부 보완(SUPPLEMENTED)
        jdbc.sql(
                        "UPDATE tenant_month_budget SET allocated = 200, paid_total = 0 WHERE target_month = :m AND tenant_id = '006'")
                .param("m", Date.valueOf(currentMonth))
                .update();
        jdbc.sql("DELETE FROM tenant_status_history WHERE tenant_id = '006' AND applied_no = 3")
                .update();
        processRideEndedEarn.execute(new ProcessRideEndedEarn.Command(
                "006",
                t11.plusSeconds(600),
                "006-rnt-partial",
                uPartial,
                t11,
                ST_1,
                t12,
                t11.plusSeconds(600),
                ST_2,
                "RETURNED",
                false,
                false));
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES ('006', 3, 2, 'ACTIVE', true, :t1030, 'LOOKUP')
                        """).param("t1030", Timestamp.from(t10.plusSeconds(1800))).update();

        recheckRecoveredEarns.execute("006");

        assertThat(jdbc.sql(
                                "SELECT result FROM earn_recheck WHERE rental_id = '006-rnt-partial' AND earn_side = 'RENT'")
                        .query(String.class)
                        .single())
                .isEqualTo("SUPPLEMENTED");
        assertThat(jdbc.sql(
                                "SELECT supplement_amount FROM earn_recheck WHERE rental_id = '006-rnt-partial' AND earn_side = 'RENT'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(50);

        // 3) 배정 저장 전(tenant_month_budget 없음 + month_plan 없음): LIMITED로 닫지 않고 earn_recheck 미생성 보류
        jdbc.sql("DELETE FROM tenant_status_history WHERE tenant_id = '006' AND applied_no = 3")
                .update();
        processRideEndedEarn.execute(new ProcessRideEndedEarn.Command(
                "006",
                t11.plusSeconds(600),
                "006-rnt-palloc",
                uPendingAlloc,
                t11,
                ST_1,
                t12,
                t11.plusSeconds(600),
                ST_2,
                "RETURNED",
                false,
                false));
        jdbc.sql("DELETE FROM tenant_month_budget WHERE target_month = :m AND tenant_id = '006'")
                .param("m", Date.valueOf(currentMonth))
                .update();
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES ('006', 3, 2, 'ACTIVE', true, :t1030, 'LOOKUP')
                        """).param("t1030", Timestamp.from(t10.plusSeconds(1800))).update();

        recheckRecoveredEarns.execute("006");

        assertThat(jdbc.sql("SELECT COUNT(*) FROM earn_recheck WHERE rental_id = '006-rnt-palloc'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(0);
    }

    @Test
    @DisplayName("F-MIL-12 30일 초과 누락일 백필: 모든 누락일 행을 만들고 1회 최대 30일만 처리하며 잔여 PENDING이 있으면 CLOSED 금지")
    void createsAllMissedDaysOver30AndCapsRunWithoutPrematureClose() {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        LocalDate thirtySixDaysAgo = yesterday.minusDays(35);
        seedActiveTenantWithBudgetAndTargets("007", now.minusSeconds(86400 * 40L), now.minusSeconds(86400 * 40L), now);

        jdbc.sql("INSERT INTO earn_reconcile_tenant (tenant_id, status, last_done_date) VALUES ('007', 'ACTIVE', :d)")
                .param("d", Date.valueOf(thirtySixDaysAgo))
                .update();
        jdbc.sql("""
                        INSERT INTO earn_reconcile_day (
                            tenant_id, target_date, status, first_count, first_local_count,
                            correction_count, correction_local_count, filled_count, is_history_checked, completed_at
                        )
                        VALUES ('007', :d, 'DONE', 0, 0, 0, 0, 0, true, :nowTs)
                        """)
                .param("d", Date.valueOf(thirtySixDaysAgo))
                .param("nowTs", Timestamp.from(now.minusSeconds(86400 * 35L)))
                .update();

        when(tenantPort.fetchStatus("007"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        TenantStatus.ACTIVE, true, 1L, now.minusSeconds(86400 * 40L), 1L, null, null, null, null)));
        when(regionalRentalPort.fetchDailyRentals(eq("007"), anyString(), any(), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("007", 0, true, yesterday, List.of(), null, 1000)));

        reconcileDailyEarns.execute();

        // 35일 누락 행이 모두 생성되어 총 36행(기존 1 + 누락 35), 1회차에 30일만 DONE 처리, 5일은 PENDING 유지
        assertThat(jdbc.sql("SELECT COUNT(*) FROM earn_reconcile_day WHERE tenant_id = '007'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(36);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM earn_reconcile_day WHERE tenant_id = '007' AND status = 'PENDING'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(5);
        assertThat(earnReconcileRepository.findTenant("007").orElseThrow().status())
                .isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("F-MIL-12 3·4단계: 보완 재판정이 배정 대기로 보류되면 마감하지 않고, 배정 저장 후 다음 대조에서 보완·마감한다")
    void blocksCloseWhenRecheckDeferredAndCompletesAfterBudgetSaved() {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        Instant t10 = yesterday.atTime(10, 0).toInstant(KST);
        Instant t11 = yesterday.atTime(11, 0).toInstant(KST);
        Instant t12 = yesterday.atTime(12, 0).toInstant(KST);

        seedActiveTenantWithBudgetAndTargets(
                "008", t10.minusSeconds(3600), t10.minusSeconds(3600), t12.plusSeconds(3600));
        // 초기 PAUSED(applied_no=2)로 오판돼 0P(TENANT_STOPPED) 저장
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES ('008', 2, 1, 'PAUSED', false, :t10, 'EVENT')
                        """).param("t10", Timestamp.from(t10)).update();

        String userDeferred = "0193d4e7-1da0-7fa4-a501-000000000801";
        String rentalId = "008-rnt-def-1";
        processRideEndedEarn.execute(new ProcessRideEndedEarn.Command(
                "008",
                t11.plusSeconds(600),
                rentalId,
                userDeferred,
                t11,
                ST_1,
                t12,
                t11.plusSeconds(600),
                ST_2,
                "RETURNED",
                false,
                false));

        // 이력 복구(applied_no=3 ACTIVE) + 당월 예산 배정 저장 전 상태(tenant_month_budget 삭제)
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES ('008', 3, 2, 'ACTIVE', true, :t1030, 'LOOKUP')
                        """).param("t1030", Timestamp.from(t10.plusSeconds(1800))).update();
        jdbc.sql("DELETE FROM tenant_month_budget WHERE target_month = :m AND tenant_id = '008'")
                .param("m", Date.valueOf(currentMonth))
                .update();

        when(tenantPort.fetchStatus("008"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        TenantStatus.ACTIVE, true, 3L, t10.plusSeconds(1800), 3L, null, null, null, null)));
        when(regionalRentalPort.fetchDailyRentals(eq("008"), eq("FIRST_END"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("008", 1, true, yesterday, List.of(), null, 1000)));
        when(regionalRentalPort.fetchDailyRentals(eq("008"), eq("CORRECTED"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("008", 0, true, yesterday, List.of(), null, 1000)));

        // 1회차: 배정 대기 보류 → CLOSED로 마감되지 않아야 함
        reconcileDailyEarns.execute();

        assertThat(earnReconcileRepository.findTenant("008").orElseThrow().status())
                .isEqualTo("ACTIVE");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM earn_recheck WHERE rental_id = :rid")
                        .param("rid", rentalId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(0);

        // 당월 예산 배정 저장 후 2회차 실행 → 250P 보완 적립 + CLOSED 마감
        jdbc.sql("""
                        INSERT INTO tenant_month_budget (
                            target_month, tenant_id, alloc_type, allocated, paid_total,
                            potential_total, status, exhaust_seq
                        )
                        VALUES (:m, '008', 'AUTO', 10000, 0, 0, 'NORMAL', 0)
                        """).param("m", Date.valueOf(currentMonth)).update();

        reconcileDailyEarns.execute();

        assertThat(jdbc.sql("SELECT earned_balance FROM mileage_account WHERE user_id = :uid")
                        .param("uid", userDeferred)
                        .query(Long.class)
                        .single())
                .isEqualTo(250L);
        assertThat(earnReconcileRepository.findTenant("008").orElseThrow().status())
                .isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("F-MIL-12 E1·E2: FIRST_END 성공 후 CORRECTED 실패 시 마감일·보완 건수를 보존하고 무응답 횟수를 0으로 초기화한다")
    void preservesFirstEndCloseDateAndResetsNoResponseDaysWhenCorrectedFails() {
        Instant now = databaseTime.now();
        LocalDate yesterday = now.atOffset(KST).toLocalDate().minusDays(1);
        Instant yStart = yesterday.atTime(10, 0).toInstant(KST);
        Instant yEnd = yesterday.atTime(10, 20).toInstant(KST);
        seedActiveTenantWithBudgetAndTargets(
                "009", yStart.minusSeconds(3600), yStart.minusSeconds(60), yEnd.plusSeconds(300));
        jdbc.sql("UPDATE tenant_snapshot SET current_status = 'ENDED', is_earn_allowed = false WHERE tenant_id = '009'")
                .update();

        // 무응답 6일 누적 상태 시드
        jdbc.sql("""
                        INSERT INTO earn_reconcile_tenant (
                            tenant_id, status, no_response_days, last_no_response_date
                        )
                        VALUES ('009', 'ACTIVE', 6, :yesterday)
                        """).param("yesterday", Date.valueOf(yesterday)).update();

        when(tenantPort.fetchStatus("009")).thenReturn(Optional.empty());
        DailyRentalItem item = new DailyRentalItem(
                "009-rnt-1",
                USER_1,
                yStart,
                ST_1,
                yStart.plusSeconds(3600),
                yEnd,
                ST_2,
                "RETURNED",
                false,
                false,
                false);
        when(regionalRentalPort.fetchDailyRentals(eq("009"), eq("FIRST_END"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.ok(new DailyRentalsPage("009", 1, true, yesterday, List.of(item), null, 1000)));
        when(regionalRentalPort.fetchDailyRentals(eq("009"), eq("CORRECTED"), eq(yesterday), isNull(), anyInt()))
                .thenReturn(FetchResult.failed());

        reconcileDailyEarns.execute();

        EarnReconcileTenantRow row = earnReconcileRepository.findTenant("009").orElseThrow();
        assertThat(row.status()).isEqualTo("ACTIVE");
        assertThat(row.noResponseDays()).isEqualTo(0);
        assertThat(row.closeDate()).isEqualTo(yesterday);
        assertThat(jdbc.sql("SELECT status FROM earn_reconcile_day WHERE tenant_id = '009' AND target_date = :d")
                        .param("d", Date.valueOf(yesterday))
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT filled_count FROM earn_reconcile_day WHERE tenant_id = '009' AND target_date = :d")
                        .param("d", Date.valueOf(yesterday))
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }
}
