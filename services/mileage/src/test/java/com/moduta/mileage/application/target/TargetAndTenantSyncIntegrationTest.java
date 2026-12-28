package com.moduta.mileage.application.target;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.mileage.application.port.TenantPort;
import com.moduta.mileage.application.port.TenantPort.TenantHistoryItem;
import com.moduta.mileage.application.port.TenantPort.TenantHistoryPage;
import com.moduta.mileage.application.port.TenantPort.TenantStatusSnapshot;
import com.moduta.mileage.application.rule.SeedInitialPayoutRule;
import com.moduta.mileage.application.target.ApplyMileagePolicy.StationPolicyItem;
import com.moduta.mileage.domain.budget.AllocType;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import com.moduta.mileage.domain.target.TargetRepository;
import com.moduta.mileage.domain.target.TargetRepository.StationTargetView;
import com.moduta.mileage.domain.target.TargetType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@IntegrationTest
@SpringBootTest
class TargetAndTenantSyncIntegrationTest {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String STATION_A = "001-0193d4e7-1da0-7fa4-a501-000000000001";
    private static final String STATION_B = "001-0193d4e7-1da0-7fa4-a501-000000000002";

    @Autowired
    SeedInitialPayoutRule seedInitialPayoutRule;

    @Autowired
    ApplyMileagePolicy applyMileagePolicy;

    @Autowired
    ApplyTenantStatusChanged applyTenantStatusChanged;

    @Autowired
    RejudgeStationTargets rejudgeStationTargets;

    @Autowired
    ReconcileTenantSnapshots reconcileTenantSnapshots;

    @Autowired
    TenantSnapshotRepository snapshotRepository;

    @Autowired
    TargetRepository targetRepository;

    @Autowired
    TenantMonthBudgetRepository tenantMonthBudgetRepository;

    @Autowired
    DatabaseTime databaseTime;

    @MockitoBean
    TenantPort tenantPort;

    @BeforeEach
    void setUp() {
        seedInitialPayoutRule.execute();
    }

    @Test
    @DisplayName("F-MIL-05 EV-PRD-01 안전 범위 적용·중복 순번 무시·최초 사본 조회(API-TNT-29·31)")
    void appliesMileagePolicyWithSafetyBoundsAndInitialTenantLookup() {
        Instant now = databaseTime.now();
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        tenantMonthBudgetRepository.saveAndFlush(
                TenantMonthBudget.create(currentMonth, "001", 10_000L, AllocType.AUTO, 10, now));

        when(tenantPort.fetchStatus("001"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        TenantStatus.ACTIVE, true, 1L, now.minusSeconds(3600), 1L, null, null, null, null)));
        when(tenantPort.fetchStatusHistories("001", null))
                .thenReturn(Optional.of(new TenantHistoryPage(
                        List.of(new TenantHistoryItem(1L, null, TenantStatus.ACTIVE, true, now.minusSeconds(3600))),
                        true,
                        null,
                        null)));

        boolean applied = applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "001",
                10L,
                "pol-10",
                "v1",
                now.minusSeconds(60),
                now.minusSeconds(60),
                now.plusSeconds(600),
                List.of(
                        // 대여 350.9 -> maxPayout(300) 상한, 반납 5.5 -> minPayout(10) 미만 0
                        new StationPolicyItem(STATION_A, true, new BigDecimal("350.9"), true, new BigDecimal("5.5")),
                        // 대여 false, 반납 120.7 -> 소수점 버림 120
                        new StationPolicyItem(
                                STATION_B, false, new BigDecimal("100"), true, new BigDecimal("120.7")))));

        assertThat(applied).isTrue();
        Map<String, StationTargetView> views =
                targetRepository.findCurrentValidTargets("001", List.of(STATION_A, STATION_B), now);
        assertThat(views.get(STATION_A).targetType()).isEqualTo(TargetType.RENT);
        assertThat(views.get(STATION_A).expectedRent()).isEqualTo(300);
        assertThat(views.get(STATION_A).expectedReturn()).isEqualTo(0);
        assertThat(views.get(STATION_B).targetType()).isEqualTo(TargetType.RETURN);
        assertThat(views.get(STATION_B).expectedReturn()).isEqualTo(120);

        // 같은 순번(10) 재수신 시 무시
        boolean stale = applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "001",
                10L,
                "pol-10-dup",
                "v1",
                now,
                now,
                now.plusSeconds(600),
                List.of(new StationPolicyItem(STATION_A, false, BigDecimal.ZERO, false, BigDecimal.ZERO))));
        assertThat(stale).isFalse();
    }

    @Test
    @DisplayName("F-MIL-05 EV-TNT-02 SCHEDULE은 대상을 바꾸지 않고, APPLY 누락 시 API-TNT-31 복구 후 appliedAt으로 재판정한다")
    void handlesTenantScheduleApplyGapAndBulkRejudge() {
        Instant now = databaseTime.now();
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        tenantMonthBudgetRepository.saveAndFlush(
                TenantMonthBudget.create(currentMonth, "001", 10_000L, AllocType.AUTO, 10, now));

        // 1. 초기 APPLY(appliedNo=1, ACTIVE)
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001",
                "APPLY",
                1L,
                1L,
                null,
                TenantStatus.ACTIVE,
                true,
                now.minusSeconds(3600),
                null,
                null,
                null,
                null));

        applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "001",
                1L,
                "pol-1",
                "v1",
                now.minusSeconds(60),
                now.minusSeconds(60),
                now.plusSeconds(600),
                List.of(new StationPolicyItem(STATION_A, true, new BigDecimal("100"), true, new BigDecimal("150")))));

        // 2. SCHEDULE(PAUSED 예정): 대상은 여전히 BOTH 유지
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001",
                "SCHEDULE",
                2L,
                null,
                null,
                null,
                null,
                null,
                10L,
                TenantStatus.PAUSED,
                false,
                now.plusSeconds(3600)));

        Map<String, StationTargetView> afterSchedule =
                targetRepository.findCurrentValidTargets("001", List.of(STATION_A), now);
        assertThat(afterSchedule.get(STATION_A).targetType()).isEqualTo(TargetType.BOTH);

        // 3. APPLY(appliedNo=3, previousAppliedNo=2 -> 2번 누락!) + API-TNT-31 복구 스텁
        Instant pauseAppliedAt = now.minusSeconds(10);
        when(tenantPort.fetchStatusHistories("001", 1L))
                .thenReturn(Optional.of(new TenantHistoryPage(
                        List.of(
                                new TenantHistoryItem(2L, 1L, TenantStatus.ACTIVE, true, now.minusSeconds(1800)),
                                new TenantHistoryItem(3L, 2L, TenantStatus.PAUSED, false, pauseAppliedAt)),
                        true,
                        null,
                        null)));

        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001", "APPLY", 4L, 3L, 2L, TenantStatus.PAUSED, false, pauseAppliedAt, null, null, null, null));

        TenantSnapshotRow snap = snapshotRepository.findByTenantId("001").orElseThrow();
        assertThat(snap.historyGap()).isFalse();
        assertThat(snap.verifiedAppliedNo()).isEqualTo(3L);

        Map<String, StationTargetView> afterPause =
                targetRepository.findCurrentValidTargets("001", List.of(STATION_A), now);
        assertThat(afterPause.get(STATION_A).targetType()).isEqualTo(TargetType.NONE);
        assertThat(afterPause.get(STATION_A).decidedAt()).isEqualTo(pauseAppliedAt);

        // 4. APPLY(appliedNo=4, ACTIVE 재개) -> 다시 BOTH
        Instant resumeAppliedAt = now.minusSeconds(5);
        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001", "APPLY", 5L, 4L, 3L, TenantStatus.ACTIVE, true, resumeAppliedAt, null, null, null, null));

        Map<String, StationTargetView> afterResume =
                targetRepository.findCurrentValidTargets("001", List.of(STATION_A), now);
        assertThat(afterResume.get(STATION_A).targetType()).isEqualTo(TargetType.BOTH);
        assertThat(afterResume.get(STATION_A).expectedRent()).isEqualTo(100);
        assertThat(afterResume.get(STATION_A).expectedReturn()).isEqualTo(150);
    }

    @Test
    @DisplayName("F-MIL-05 예산 소진 중단(BUDGET_STOP) 및 예산 증액 재개(BUDGET_RESUME) 대여소 대상 재판정")
    void rejudgesOnBudgetExhaustedAndResumed() {
        Instant now = databaseTime.now();
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        TenantMonthBudget budget = tenantMonthBudgetRepository.saveAndFlush(
                TenantMonthBudget.create(currentMonth, "001", 10_000L, AllocType.AUTO, 10, now));

        applyTenantStatusChanged.execute(new ApplyTenantStatusChanged.Command(
                "001",
                "APPLY",
                1L,
                1L,
                null,
                TenantStatus.ACTIVE,
                true,
                now.minusSeconds(3600),
                null,
                null,
                null,
                null));
        applyMileagePolicy.execute(new ApplyMileagePolicy.Command(
                "001",
                1L,
                "pol-1",
                "v1",
                now.minusSeconds(60),
                now.minusSeconds(60),
                now.plusSeconds(600),
                List.of(new StationPolicyItem(STATION_A, true, new BigDecimal("100"), false, BigDecimal.ZERO))));

        // 예산 소진 전환 후 stopTargetsOnBudgetExhausted 호출
        budget.adjust(5L, 10, now);
        tenantMonthBudgetRepository.saveAndFlush(budget);
        rejudgeStationTargets.stopTargetsOnBudgetExhausted("001", currentMonth, budget.getExhaustSeq());

        assertThat(targetRepository
                        .findCurrentValidTargets("001", List.of(STATION_A), now)
                        .get(STATION_A)
                        .targetType())
                .isEqualTo(TargetType.NONE);

        // 예산 증액 재개 후 rejudgeTargetsOnBudgetResumed 호출
        budget.adjust(5_000L, 10, now);
        tenantMonthBudgetRepository.saveAndFlush(budget);
        rejudgeStationTargets.rejudgeTargetsOnBudgetResumed("001", currentMonth);

        StationTargetView resumed = targetRepository
                .findCurrentValidTargets("001", List.of(STATION_A), now)
                .get(STATION_A);
        assertThat(resumed.targetType()).isEqualTo(TargetType.RENT);
        assertThat(resumed.expectedRent()).isEqualTo(100);
    }

    @Test
    @DisplayName("F-MIL-05 일일 사본 대조는 API-TNT-29로 최신 상태를 맞추고 누락 이력을 복구한다")
    void reconcilesTenantSnapshotsDaily() {
        Instant now = databaseTime.now();
        when(tenantPort.fetchStatus("001"))
                .thenReturn(Optional.of(new TenantStatusSnapshot(
                        TenantStatus.ACTIVE, true, 2L, now.minusSeconds(600), 2L, null, null, null, null)));
        when(tenantPort.fetchStatus("002")).thenReturn(Optional.empty());
        when(tenantPort.fetchStatusHistories("001", null))
                .thenReturn(Optional.of(new TenantHistoryPage(
                        List.of(
                                new TenantHistoryItem(1L, null, TenantStatus.READY, false, now.minusSeconds(7200)),
                                new TenantHistoryItem(2L, 1L, TenantStatus.ACTIVE, true, now.minusSeconds(600))),
                        true,
                        null,
                        null)));

        int count = reconcileTenantSnapshots.execute();

        assertThat(count).isEqualTo(1);
        TenantSnapshotRow snap = snapshotRepository.findByTenantId("001").orElseThrow();
        assertThat(snap.currentStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(snap.verifiedAppliedNo()).isEqualTo(2L);
        assertThat(snap.historyGap()).isFalse();
    }
}
