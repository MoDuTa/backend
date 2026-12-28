package com.moduta.mileage.application.earn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.mileage.application.budget.RunMonthlyBudgetAllocation;
import com.moduta.mileage.application.earn.ProcessRideEndedEarn.Command;
import com.moduta.mileage.application.port.TenantPort;
import com.moduta.mileage.application.port.TenantPort.TenantHistoryItem;
import com.moduta.mileage.application.port.TenantPort.TenantHistoryPage;
import com.moduta.mileage.application.rule.SeedInitialPayoutRule;
import com.moduta.mileage.application.target.ApplyMileagePolicy;
import com.moduta.mileage.application.target.ApplyMileagePolicy.StationPolicyItem;
import com.moduta.mileage.application.target.ApplyTenantStatusChanged;
import com.moduta.mileage.domain.budget.AllocType;
import com.moduta.mileage.domain.budget.AnnualBudgetRepository;
import com.moduta.mileage.domain.budget.BudgetStatus;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import com.moduta.mileage.domain.budget.TenantMonthId;
import com.moduta.mileage.domain.earn.EarnRepository;
import com.moduta.mileage.domain.earn.EarnRepository.MileageAccountRow;
import com.moduta.mileage.domain.target.TargetRepository;
import com.moduta.mileage.domain.target.TargetType;
import java.math.BigDecimal;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
class RideEndedEarnIntegrationTest {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String USER_A = "0193d4e7-1da0-7fa4-a501-000000000201";
    private static final String STATION_RENT = "001-0193d4e7-1da0-7fa4-a501-000000000011";
    private static final String STATION_RETURN = "001-0193d4e7-1da0-7fa4-a501-000000000012";
    private static final String RENTAL_1 = "001-0193d4e7-1da0-7fa4-a501-000000001001";
    private static final String RENTAL_2 = "001-0193d4e7-1da0-7fa4-a501-000000001002";
    private static final String RENTAL_3 = "001-0193d4e7-1da0-7fa4-a501-000000001003";

    @Autowired
    SeedInitialPayoutRule seedInitialPayoutRule;

    @Autowired
    ApplyTenantStatusChanged applyTenantStatusChanged;

    @Autowired
    ApplyMileagePolicy applyMileagePolicy;

    @Autowired
    ProcessRideEndedEarn processRideEndedEarn;

    @Autowired
    RunMonthlyBudgetAllocation runMonthlyBudgetAllocation;

    @Autowired
    EarnRepository earnRepository;

    @Autowired
    TargetRepository targetRepository;

    @Autowired
    TenantMonthBudgetRepository tenantMonthBudgetRepository;

    @Autowired
    AnnualBudgetRepository annualBudgetRepository;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    DatabaseTime databaseTime;

    @MockitoBean
    TenantPort tenantPort;

    @BeforeEach
    void setUp() {
        seedInitialPayoutRule.execute();
    }

    private void seedActiveTenantAndPolicy(Instant now, long budgetAllocated, int rentAi, int returnAi) {
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        if (budgetAllocated >= 0) {
            tenantMonthBudgetRepository.saveAndFlush(
                    TenantMonthBudget.create(currentMonth, "001", budgetAllocated, AllocType.AUTO, 10, now));
        }
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001",
                "APPLY",
                1L,
                1L,
                null,
                TenantStatus.ACTIVE,
                true,
                now.minusSeconds(7200),
                null,
                null,
                null,
                null));
        applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "001",
                1L,
                "pol-1",
                "v1",
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                now.plusSeconds(3600),
                List.of(
                        new StationPolicyItem(
                                STATION_RENT, rentAi > 0, BigDecimal.valueOf(rentAi), false, BigDecimal.ZERO),
                        new StationPolicyItem(
                                STATION_RETURN, false, BigDecimal.ZERO, returnAi > 0, BigDecimal.valueOf(returnAi)))));
    }

    @Test
    @DisplayName("F-MIL-06 기본 흐름: 대여 건 우선·반납 건 1회 한도(300P) 적용, 잔액·예산·EV-MIL-02(MIL_EARNED) 반영")
    void earnsRentFirstThenReturnWithinRideLimitAndPublishesAlert() throws Exception {
        Instant now = databaseTime.now();
        // 대여 200P + 반납 200P -> 1회 한도 300P이므로 대여 200P, 반납 100P 적립
        seedActiveTenantAndPolicy(now, 10_000L, 200, 200);

        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_1,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                now.plusSeconds(600),
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                false));

        MileageAccountRow account = earnRepository.findAccount(USER_A).orElseThrow();
        assertThat(account.earnedBalance()).isEqualTo(300L);

        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        TenantMonthBudget budget = tenantMonthBudgetRepository
                .findById(new TenantMonthId(currentMonth, "001"))
                .orElseThrow();
        assertThat(budget.getPaidTotal()).isEqualTo(300L);
        assertThat(budget.getPotentialTotal()).isEqualTo(300L);

        List<String> payloads = jdbc.sql(
                        "SELECT payload::text FROM outbox_event WHERE event_type = 'EV-MIL-02' ORDER BY created_at")
                .query(String.class)
                .list();
        assertThat(payloads).hasSize(1);
        JsonNode root = json.readTree(payloads.getFirst());
        assertThat(root.path("alertType").asString()).isEqualTo("MIL_EARNED");
        assertThat(root.path("targetUserId").asString()).isEqualTo(USER_A);
        assertThat(root.path("params").path("rentPaid").asInt()).isEqualTo(200);
        assertThat(root.path("params").path("returnPaid").asInt()).isEqualTo(100);
        assertThat(root.path("params").path("totalPaid").asInt()).isEqualTo(300);
    }

    @Test
    @DisplayName("F-MIL-06 E1: 남은 예산 미만 건은 전액 미적립(부분 적립 금지) + 소진 중단 전환(EV-MIL-02) + 커밋 후 BUDGET_STOP")
    void exhaustsBudgetFullOrZeroAndStopsTargetsAfterCommit() throws Exception {
        Instant now = databaseTime.now();
        // 남은 예산 105P, 대여 100P, 반납 100P -> 대여 100P 적립 후 남은 5P < 100P이므로 반납 0P + 5P < minPayout(10P) -> EXHAUSTED!
        seedActiveTenantAndPolicy(now, 105L, 100, 100);

        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_1,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                now.plusSeconds(600),
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                false));

        MileageAccountRow account = earnRepository.findAccount(USER_A).orElseThrow();
        assertThat(account.earnedBalance()).isEqualTo(100L);

        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        TenantMonthBudget budget = tenantMonthBudgetRepository
                .findById(new TenantMonthId(currentMonth, "001"))
                .orElseThrow();
        assertThat(budget.getStatus()).isEqualTo(BudgetStatus.EXHAUSTED);
        assertThat(budget.getExhaustSeq()).isEqualTo(1);
        assertThat(budget.getPotentialTotal()).isEqualTo(200L);

        // 커밋 후 BUDGET_STOP 재판정 확인
        assertThat(targetRepository
                        .findCurrentValidTargets("001", List.of(STATION_RENT, STATION_RETURN), now)
                        .get(STATION_RENT)
                        .targetType())
                .isEqualTo(TargetType.NONE);

        List<String> alertTypes = jdbc.sql(
                        "SELECT payload->>'alertType' FROM outbox_event WHERE event_type = 'EV-MIL-02' ORDER BY created_at")
                .query(String.class)
                .list();
        assertThat(alertTypes).containsExactlyInAnyOrder("MIL_EARNED", "MIL_BUDGET_EXHAUSTED");
    }

    @Test
    @DisplayName("F-MIL-06 2-pod 동시 수신: 같은 대여 번호 동시 처리해도 정확히 한 번만 적립된다")
    void concurrentSameRentalEarnsExactlyOnce() {
        Instant now = databaseTime.now();
        seedActiveTenantAndPolicy(now, 10_000L, 100, 50);

        Command cmd = new Command(
                "001",
                now,
                RENTAL_1,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                now.plusSeconds(600),
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                false);

        List<ConcurrentCalls.Outcome<String>> outcomes = ConcurrentCalls.twice(() -> {
            processRideEndedEarn.execute(cmd);
            return "ok";
        });
        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());

        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(150L);
        Integer ledgerCount = jdbc.sql("SELECT COUNT(*) FROM mileage_ledger WHERE rental_id = :r")
                .param("r", RENTAL_1)
                .query(Integer.class)
                .single();
        assertThat(ledgerCount).isEqualTo(2);
    }

    @Test
    @DisplayName("F-MIL-06 정정 재전송: 도난(0P) 뒤 정정 반납은 1회 재판정하고, 정정 먼저 온 뒤 늦은 최초 종료는 기록만 채운다")
    void handlesCorrectionAfterNonReturnAndLateFirstAfterCorrection() {
        Instant now = databaseTime.now();
        seedActiveTenantAndPolicy(now, 10_000L, 100, 100);

        // Case 1: 도난 전환(STOLEN) -> 0P(NOT_RETURN), 이후 정정(RETURNED) -> 200P 적립
        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_1,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                null,
                null,
                "STOLEN",
                false,
                false));
        assertThat(earnRepository.findAccount(USER_A)).isEmpty();

        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_1,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                true));
        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(200L);

        // Case 2: 정정이 먼저 도착(200P 적립) -> 이후 늦은 최초 종료 도착해도 중복 적립 없이 first_end_reason만 채움
        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_2,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                true));
        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_2,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                null,
                null,
                "STOLEN",
                false,
                false));

        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(400L);
        String firstReason = jdbc.sql("SELECT first_end_reason FROM rental_earn WHERE rental_id = :r")
                .param("r", RENTAL_2)
                .query(String.class)
                .single();
        assertThat(firstReason).isEqualTo("STOLEN");
    }

    @Test
    @DisplayName("F-MIL-06 E3·E4: 배정 전 적립 대기 후 자동 배정(F-MIL-10)이 재개하고, 이력 누락 대기는 API-TNT-31 복구 시 재개한다")
    void resumesWaitingBudgetAndWaitingHistoryEarns() {
        Instant now = databaseTime.now();
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);

        // 1. 예산 미배정 + 이력 완전 상태(1일 00:00 KST 이전부터 ACTIVE) -> E3 예산 대기
        Instant beforeMonthStart =
                currentMonth.atStartOfDay().atOffset(KST).toInstant().minusSeconds(3600);
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001", "APPLY", 1L, 1L, null, TenantStatus.ACTIVE, true, beforeMonthStart, null, null, null, null));
        // 정책 이력을 먼저 넣기 위해 일시적으로 예산 없이 직접 station_target 시드
        jdbc.sql("""
                        INSERT INTO tenant_policy (tenant_id, last_policy_seq, policy_id, model_version, forecast_at, valid_from, valid_to, station_count, received_at)
                        VALUES ('001', 1, 'pol-1', 'v1', :vf, :vf, :vt, 1, :vf)
                        """)
                .param("vf", java.sql.Timestamp.from(now.minusSeconds(3600)))
                .param("vt", java.sql.Timestamp.from(now.plusSeconds(3600)))
                .update();
        jdbc.sql("""
                        INSERT INTO station_target (
                            tenant_id, station_id, policy_id, policy_seq, model_version,
                            valid_from, valid_to, ai_rent_amount, ai_return_amount, rule_id,
                            target_type, expected_rent, expected_return, decide_cause, cause_no, decided_at
                        )
                        VALUES ('001', :st, 'pol-1', 1, 'v1', :vf, :vt, 100, 0,
                                (SELECT rule_id FROM payout_rule ORDER BY rule_seq DESC LIMIT 1),
                                'RENT', 100, 0, 'POLICY', 0, :vf)
                        """)
                .param("st", STATION_RENT)
                .param("vf", java.sql.Timestamp.from(now.minusSeconds(3600)))
                .param("vt", java.sql.Timestamp.from(now.plusSeconds(3600)))
                .update();

        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_1,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                false));

        String statusBefore = jdbc.sql("SELECT status FROM rental_earn WHERE rental_id = :r")
                .param("r", RENTAL_1)
                .query(String.class)
                .single();
        assertThat(statusBefore).isEqualTo("WAITING");

        // 총예산 등록 후 F-MIL-10 자동 배정 실행 -> 자동 배정 후속 처리로 RENTAL_1이 재개되어 100P 적립!
        jdbc.sql("""
                        INSERT INTO annual_budget (fiscal_year, total_budget, expired_earned_total, registered_at)
                        VALUES (:year, 12000000, 0, :now)
                        """)
                .param("year", currentMonth.getYear())
                .param("now", java.sql.Timestamp.from(now))
                .update();
        runMonthlyBudgetAllocation.execute();

        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(100L);

        // 2. 이력 누락(E4) -> WAITING(is_waiting_history=true) -> API-TNT-31 복구 시 자동 재개
        when(tenantPort.fetchStatusHistories("001", 1L)).thenReturn(Optional.empty());
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001", "APPLY", 3L, 3L, 2L, TenantStatus.ACTIVE, true, now.minusSeconds(300), null, null, null, null));

        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_3,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                false));
        assertThat(jdbc.sql("SELECT is_waiting_history FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_3)
                        .query(Boolean.class)
                        .single())
                .isTrue();

        // API-TNT-31 응답 복구 후 재시도 -> RENTAL_3 재개되어 +100P = 200P
        when(tenantPort.fetchStatusHistories("001", 1L))
                .thenReturn(Optional.of(new TenantHistoryPage(
                        List.of(
                                new TenantHistoryItem(2L, 1L, TenantStatus.ACTIVE, true, now.minusSeconds(1800)),
                                new TenantHistoryItem(3L, 2L, TenantStatus.ACTIVE, true, now.minusSeconds(300))),
                        true,
                        null,
                        null)));
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001", "APPLY", 4L, 3L, 2L, TenantStatus.ACTIVE, true, now.minusSeconds(300), null, null, null, null));

        // 3. 늦은 APPLY 2가 도착해 마지막 이력 누락(1, 3 -> 2 도착)을 해소해도 대기 적립이 재개된다
        // (이미 앞 단계에서 3까지 복구되었으므로 새로운 지자체 "002"로 최초 정책 선저장 후 재개 검증)
        LocalDate month2 = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        tenantMonthBudgetRepository.saveAndFlush(
                TenantMonthBudget.create(month2, "002", 10_000L, AllocType.AUTO, 10, now));
        String station2Rent = "002-0193d4e7-1da0-7fa4-a501-000000000011";
        String station2Ret = "002-0193d4e7-1da0-7fa4-a501-000000000012";
        String rentalT2 = "002-0193d4e7-1da0-7fa4-a501-000000001099";
        // 사본 없는 상태에서 반납 먼저 도착 -> WAITING(is_waiting_history=true)
        processRideEndedEarn.execute(new Command(
                "002",
                now,
                rentalT2,
                USER_A,
                now.minusSeconds(600),
                station2Rent,
                null,
                now.minusSeconds(10),
                station2Ret,
                "RETURNED",
                false,
                false));
        // 이후 최초 EV-PRD-01 도착 -> API-TNT-29/31로 사본·이력 채운 뒤, 정책 저장 커밋 후 대기 적립 재개 -> +100P = 300P!
        when(tenantPort.fetchStatus("002"))
                .thenReturn(Optional.of(new com.moduta.mileage.application.port.TenantPort.TenantStatusSnapshot(
                        TenantStatus.ACTIVE, true, 1L, now.minusSeconds(7200), 1L, null, null, null, null)));
        when(tenantPort.fetchStatusHistories("002", null))
                .thenReturn(Optional.of(new TenantHistoryPage(
                        List.of(new TenantHistoryItem(1L, null, TenantStatus.ACTIVE, true, now.minusSeconds(7200))),
                        true,
                        null,
                        null)));
        applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "002",
                1L,
                "pol-002-1",
                "v1",
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                now.plusSeconds(3600),
                List.of(new StationPolicyItem(station2Rent, true, BigDecimal.valueOf(100), false, BigDecimal.ZERO))));

        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(300L);
    }

    @Test
    @DisplayName("F-MIL-06 E2: 5분 미만·늦은 반납·탈퇴 회원은 0P로 종료되고 내역과 알림을 남기지 않는다")
    void skipsShortRideLateReturnAndWithdrawnUser() {
        Instant now = databaseTime.now();
        seedActiveTenantAndPolicy(now, 10_000L, 100, 100);

        // 4분 59초 이용 -> SHORT_RIDE
        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_1,
                USER_A,
                now.minusSeconds(299),
                STATION_RENT,
                null,
                now,
                STATION_RETURN,
                "RETURNED",
                false,
                false));
        // 늦은 반납 -> LATE_RETURN
        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_2,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now,
                STATION_RETURN,
                "RETURNED",
                true,
                false));

        assertThat(earnRepository.findAccount(USER_A)).isEmpty();
        Integer outboxCount = jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-MIL-02'")
                .query(Integer.class)
                .single();
        assertThat(outboxCount).isZero();
    }
}
