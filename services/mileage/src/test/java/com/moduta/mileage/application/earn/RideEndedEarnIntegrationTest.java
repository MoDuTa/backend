package com.moduta.mileage.application.earn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

        // Case 1: 도난 전환(THEFT_CONVERTED, endedAt 전달되어도 returned_at은 NULL 저장) -> 0P(NOT_RETURN), 이후 정정(RETURNED) -> 200P
        // 적립
        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_1,
                USER_A,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now.minusSeconds(30),
                STATION_RETURN,
                "THEFT_CONVERTED",
                false,
                false));
        assertThat(earnRepository.findAccount(USER_A)).isEmpty();
        assertThat(jdbc.sql("SELECT returned_at IS NULL FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_1)
                        .query(Boolean.class)
                        .single())
                .isTrue();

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
                "THEFT_CONVERTED",
                false,
                false));

        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(400L);
        String firstReason = jdbc.sql("SELECT first_end_reason FROM rental_earn WHERE rental_id = :r")
                .param("r", RENTAL_2)
                .query(String.class)
                .single();
        assertThat(firstReason).isEqualTo("THEFT_CONVERTED");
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

        // 3. 사본 없는 신규 지자체 "002"에 반납 먼저 도착 -> 최초 EV-PRD-01 정책 저장 커밋 후 대기 적립 재개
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

        // 탈퇴 회원 -> WITHDRAWN
        String withdrawnUser = "0193d4e7-1da0-7fa4-a501-000000000299";
        jdbc.sql("""
                        INSERT INTO mileage_account (user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn, withdrawn_at)
                        VALUES (:u, 0, 0, 0, 0, true, :w)
                        """)
                .param("u", withdrawnUser)
                .param("w", java.sql.Timestamp.from(now.minusSeconds(3600)))
                .update();
        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_3,
                withdrawnUser,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now,
                STATION_RETURN,
                "RETURNED",
                false,
                false));
        assertThat(jdbc.sql("SELECT skip_reason FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_3)
                        .query(String.class)
                        .single())
                .isEqualTo("WITHDRAWN");
        assertThat(earnRepository.findAccount(withdrawnUser).orElseThrow().earnedBalance())
                .isZero();

        assertThat(earnRepository.findAccount(USER_A)).isEmpty();
        Integer outboxCount = jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'EV-MIL-02'")
                .query(Integer.class)
                .single();
        assertThat(outboxCount).isZero();
    }

    @Test
    @DisplayName("F-MIL-06 10분 경계 직후 반납: 새 정책 도착 전 유예 60초 내에는 재시도 예외로 롤백하고, 정책 도착 후 정상 적립된다")
    void retriesReturnAtTenMinuteBoundaryUntilNewPolicyArrives() {
        Instant now = databaseTime.now();
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        tenantMonthBudgetRepository.saveAndFlush(
                TenantMonthBudget.create(currentMonth, "001", 10_000L, AllocType.AUTO, 10, now));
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

        // 앞 정책은 now - 10초(경계)에 종료됨
        Instant boundary = now.minusSeconds(10);
        applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "001",
                1L,
                "pol-1",
                "v1",
                boundary.minusSeconds(600),
                boundary.minusSeconds(600),
                boundary,
                List.of(new StationPolicyItem(STATION_RENT, false, BigDecimal.ZERO, false, BigDecimal.ZERO))));

        // 경계 직후(boundary + 1초) 반납이 새 정책보다 먼저 도착 -> 유예 60초 이내라 PolicyNotYetArrivedException(롤백)
        Command returnAfterBoundary = new Command(
                "001",
                now,
                RENTAL_1,
                USER_A,
                boundary.minusSeconds(400),
                STATION_RENT,
                null,
                boundary.plusSeconds(1),
                STATION_RETURN,
                "RETURNED",
                false,
                false);
        assertThatThrownBy(() -> processRideEndedEarn.execute(returnAfterBoundary))
                .isInstanceOf(ProcessRideEndedEarn.PolicyNotYetArrivedException.class);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_1)
                        .query(Integer.class)
                        .single())
                .isZero();

        // 새 정책(validFrom=boundary, validTo=boundary+600s) 도착 후 재시도 -> 100P 정상 적립
        applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "001",
                2L,
                "pol-2",
                "v1",
                boundary,
                boundary,
                boundary.plusSeconds(600),
                List.of(new StationPolicyItem(STATION_RETURN, false, BigDecimal.ZERO, true, BigDecimal.valueOf(100)))));
        processRideEndedEarn.execute(returnAfterBoundary);
        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(100L);

        // 유예 60초가 지난 과거 경계 반납은 정책이 없어도 예외 없이 NO_TARGET 0P로 확정된다
        Instant oldBoundary = now.minusSeconds(120);
        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_2,
                USER_A,
                oldBoundary.minusSeconds(600),
                STATION_RENT,
                null,
                oldBoundary.plusSeconds(1),
                STATION_RETURN,
                "RETURNED",
                false,
                false));
        assertThat(jdbc.sql("SELECT return_zero_reason FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_2)
                        .query(String.class)
                        .single())
                .isEqualTo("NO_TARGET");
    }

    @Test
    @DisplayName("F-MIL-06 하루(600P)·한 달(6,000P) 한도 및 같은 회원 두 대여 동시 처리 시 하루 한도를 넘지 않는다")
    void enforcesDailyAndMonthlyLimitsIncludingConcurrentRentals() {
        Instant now = databaseTime.now();
        seedActiveTenantAndPolicy(now, 100_000L, 200, 200);

        // 1. 하루 한도 600P: 이미 500P 적립된 상태에서 300P(1회 한도) 반납 -> 남은 100P만 적립, 다음 반납은 LIMIT 0P
        LocalDate limitDate = now.minusSeconds(10).atOffset(KST).toLocalDate();
        jdbc.sql("""
                        INSERT INTO mileage_account (user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn)
                        VALUES (:u, 500, 0, 0, 0, false)
                        """).param("u", USER_A).update();
        jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, tenant_id, entry_type, amount, earned_delta, migrated_delta,
                            occurred_at, rental_id, earn_side, station_id, limit_date
                        )
                        VALUES (
                            '0193d4e7-1da0-7fa4-a501-000000007001', :u, '001', 'EARN', 500, 500, 0,
                            :occ, '001-0193d4e7-1da0-7fa4-a501-000000007001', 'RENT', :st, :ld
                        )
                        """)
                .param("u", USER_A)
                .param("occ", java.sql.Timestamp.from(now.minusSeconds(1800)))
                .param("st", STATION_RENT)
                .param("ld", java.sql.Date.valueOf(limitDate))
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
        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(600L);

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
                false));
        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(600L);
        assertThat(jdbc.sql("SELECT rent_zero_reason FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_2)
                        .query(String.class)
                        .single())
                .isEqualTo("LIMIT");

        // 2. 한 달 한도 6,000P: 이번 달 다른 날에 이미 5,950P 적립된 회원은 50P만 적립
        String userMonthly = "0193d4e7-1da0-7fa4-a501-000000000202";
        LocalDate otherDayInMonth = limitDate.getDayOfMonth() == 1 ? limitDate.plusDays(1) : limitDate.minusDays(1);
        jdbc.sql("""
                        INSERT INTO mileage_account (user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn)
                        VALUES (:u, 5950, 0, 0, 0, false)
                        """).param("u", userMonthly).update();
        jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, tenant_id, entry_type, amount, earned_delta, migrated_delta,
                            occurred_at, rental_id, earn_side, station_id, limit_date
                        )
                        VALUES (
                            '0193d4e7-1da0-7fa4-a501-000000007002', :u, '001', 'EARN', 5950, 5950, 0,
                            :occ, '001-0193d4e7-1da0-7fa4-a501-000000007002', 'RENT', :st, :ld
                        )
                        """)
                .param("u", userMonthly)
                .param("occ", java.sql.Timestamp.from(now.minusSeconds(1800)))
                .param("st", STATION_RENT)
                .param("ld", java.sql.Date.valueOf(otherDayInMonth))
                .update();
        processRideEndedEarn.execute(new Command(
                "001",
                now,
                RENTAL_3,
                userMonthly,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                false));
        assertThat(earnRepository.findAccount(userMonthly).orElseThrow().earnedBalance())
                .isEqualTo(6_000L);

        // 3. 같은 회원의 서로 다른 두 대여 동시 처리: 각각 300P + 300P = 600P, 기존 400P 상태에서 동시 처리해도 합계 600P 초과 불가
        String userConcurrent = "0193d4e7-1da0-7fa4-a501-000000000203";
        jdbc.sql("""
                        INSERT INTO mileage_account (user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn)
                        VALUES (:u, 400, 0, 0, 0, false)
                        """).param("u", userConcurrent).update();
        jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, tenant_id, entry_type, amount, earned_delta, migrated_delta,
                            occurred_at, rental_id, earn_side, station_id, limit_date
                        )
                        VALUES (
                            '0193d4e7-1da0-7fa4-a501-000000007003', :u, '001', 'EARN', 400, 400, 0,
                            :occ, '001-0193d4e7-1da0-7fa4-a501-000000007003', 'RENT', :st, :ld
                        )
                        """)
                .param("u", userConcurrent)
                .param("occ", java.sql.Timestamp.from(now.minusSeconds(1800)))
                .param("st", STATION_RENT)
                .param("ld", java.sql.Date.valueOf(limitDate))
                .update();

        Command c1 = new Command(
                "001",
                now,
                "001-0193d4e7-1da0-7fa4-a501-000000007011",
                userConcurrent,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                false);
        Command c2 = new Command(
                "001",
                now,
                "001-0193d4e7-1da0-7fa4-a501-000000007012",
                userConcurrent,
                now.minusSeconds(600),
                STATION_RENT,
                null,
                now.minusSeconds(10),
                STATION_RETURN,
                "RETURNED",
                false,
                false);
        List<ConcurrentCalls.Outcome<String>> outcomes = ConcurrentCalls.together(
                () -> {
                    processRideEndedEarn.execute(c1);
                    return "ok";
                },
                () -> {
                    processRideEndedEarn.execute(c2);
                    return "ok";
                });
        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(earnRepository.findAccount(userConcurrent).orElseThrow().earnedBalance())
                .isEqualTo(600L);
    }

    @Test
    @DisplayName("F-MIL-06 총예산 없는 달(NO_BUDGET)은 대기 없이 0P 확정, 대여 ACTIVE·반납 PAUSED는 반납만 TENANT_STOPPED 0P")
    void handlesNoBudgetMonthAndReturnTimeTenantStopped() {
        Instant now = databaseTime.now();
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);

        // 1. 총예산 없는 달(NO_BUDGET): F-MIL-10 실행으로 NO_BUDGET 기록 -> 대기 없이 NO_BUDGET 0P 확정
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
        runMonthlyBudgetAllocation.execute();
        applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "001",
                1L,
                "pol-1",
                "v1",
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                now.plusSeconds(3600),
                List.of(
                        new StationPolicyItem(STATION_RENT, true, BigDecimal.valueOf(100), false, BigDecimal.ZERO),
                        new StationPolicyItem(STATION_RETURN, false, BigDecimal.ZERO, true, BigDecimal.valueOf(100)))));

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
        assertThat(jdbc.sql("SELECT status FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_1)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("SELECT rent_zero_reason FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_1)
                        .query(String.class)
                        .single())
                .isEqualTo("NO_BUDGET");

        // 2. 예산 배정 후, 대여 시점(now - 600s) ACTIVE -> 반납 시점(now - 10s) PAUSED(now - 60s 적용)
        tenantMonthBudgetRepository.saveAndFlush(
                TenantMonthBudget.create(currentMonth, "001", 10_000L, AllocType.ADJUSTED, 10, now));
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001", "APPLY", 2L, 2L, 1L, TenantStatus.PAUSED, false, now.minusSeconds(60), null, null, null, null));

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
                false));
        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(100L);
        assertThat(jdbc.sql("SELECT return_zero_reason FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_2)
                        .query(String.class)
                        .single())
                .isEqualTo("TENANT_STOPPED");
    }

    @Test
    @DisplayName("F-MIL-05·06 늦은 APPLY 2가 마지막 누락(1, 3)을 해소하면 대기 적립이 자동 재개된다")
    void lateApplyClosingLastGapResumesWaitingHistoryEarn() {
        Instant now = databaseTime.now();
        seedActiveTenantAndPolicy(now, 10_000L, 100, 0);

        // APPLY 3 도착(2번 누락), API-TNT-31 무응답 -> historyGap = true
        when(tenantPort.fetchStatusHistories("001", 1L)).thenReturn(Optional.empty());
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001", "APPLY", 3L, 3L, 2L, TenantStatus.ACTIVE, true, now.minusSeconds(300), null, null, null, null));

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
        assertThat(jdbc.sql("SELECT is_waiting_history FROM rental_earn WHERE rental_id = :r")
                        .param("r", RENTAL_1)
                        .query(Boolean.class)
                        .single())
                .isTrue();

        // 늦은 APPLY 2가 도착해 1 -> 2 -> 3 연속 연결(historyGap=false, currentAdvanced=false) -> 대기 적립 재개!
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001", "APPLY", 2L, 2L, 1L, TenantStatus.ACTIVE, true, now.minusSeconds(1800), null, null, null, null));

        assertThat(earnRepository.findAccount(USER_A).orElseThrow().earnedBalance())
                .isEqualTo(100L);
    }
}
