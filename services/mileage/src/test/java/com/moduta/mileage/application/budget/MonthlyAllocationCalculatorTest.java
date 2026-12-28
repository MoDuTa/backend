package com.moduta.mileage.application.budget;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.mileage.application.budget.MonthlyAllocationCalculator.PlannedTenantAllocation;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository.ActiveTenantStationCount;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository.PreviousMonthPotential;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MonthlyAllocationCalculatorTest {

    @Test
    @DisplayName("F-MIL-10 10% 대여소 수·90% 잠재 지급액 비율로 배정하고 지난달 계획에 없던 신규 지자체는 대여소당 평균으로 추정한다")
    void calculates10And90SplitWithEstimationForNewTenant() {
        List<ActiveTenantStationCount> active =
                List.of(new ActiveTenantStationCount("001", 70), new ActiveTenantStationCount("002", 30));
        List<PreviousMonthPotential> prev = List.of(new PreviousMonthPotential("001", 70, 2_000_000L));

        List<PlannedTenantAllocation> result = MonthlyAllocationCalculator.calculate(9_500_000L, active, prev);

        assertThat(result).hasSize(2);
        PlannedTenantAllocation seoul = result.get(0);
        PlannedTenantAllocation daejeon = result.get(1);

        assertThat(seoul.tenantId()).isEqualTo("001");
        assertThat(seoul.estimated()).isFalse();
        assertThat(seoul.potentialBasis()).isEqualTo(2_000_000L);
        assertThat(seoul.plannedAmount()).isEqualTo(6_650_001L);

        assertThat(daejeon.tenantId()).isEqualTo("002");
        assertThat(daejeon.estimated()).isTrue();
        assertThat(daejeon.potentialBasis()).isEqualTo(857_142L);
        assertThat(daejeon.plannedAmount()).isEqualTo(2_849_998L);
    }

    @Test
    @DisplayName("F-MIL-10 지난달 계획·기록이 하나도 없으면 전국 한도 100%를 대여소 수 비율로 나눈다")
    void fallsBackTo100PercentStationRatioWhenNoPreviousRecords() {
        List<ActiveTenantStationCount> active =
                List.of(new ActiveTenantStationCount("001", 3), new ActiveTenantStationCount("002", 1));

        List<PlannedTenantAllocation> result = MonthlyAllocationCalculator.calculate(1_000L, active, List.of());

        assertThat(result).extracting(PlannedTenantAllocation::plannedAmount).containsExactly(750L, 250L);
        assertThat(result).allSatisfy(item -> assertThat(item.estimated()).isFalse());
    }

    @Test
    @DisplayName("F-MIL-10 활성 지자체가 없거나 대여소 수가 0이면 0으로 나누지 않고 안전하게 처리한다")
    void handlesEmptyOrZeroStationsSafely() {
        assertThat(MonthlyAllocationCalculator.calculate(1_000_000L, List.of(), List.of()))
                .isEmpty();

        List<PlannedTenantAllocation> zeroStations = MonthlyAllocationCalculator.calculate(
                1_000_000L, List.of(new ActiveTenantStationCount("001", 0)), List.of());
        assertThat(zeroStations).hasSize(1);
        assertThat(zeroStations.getFirst().plannedAmount()).isEqualTo(0L);
    }

    @Test
    @DisplayName("F-MIL-10 5단계 D-MIL-16 지난달 계획에 있었으나 잠재 지급액이 0P인 지자체는 추정하지 않고 잠재 지급 몫 0P로 유지한다")
    void plannedTenantWithZeroPotentialIsNotEstimated() {
        List<ActiveTenantStationCount> active = List.of(
                new ActiveTenantStationCount("001", 50),
                new ActiveTenantStationCount("002", 50),
                new ActiveTenantStationCount("003", 50));
        // 001: 1,000,000P, 002: 계획 있었으나 0P(정책 제외 지역), 003: 지난달 계획 없음(신규)
        List<PreviousMonthPotential> prev =
                List.of(new PreviousMonthPotential("001", 50, 1_000_000L), new PreviousMonthPotential("002", 50, 0L));

        List<PlannedTenantAllocation> result = MonthlyAllocationCalculator.calculate(1_000_000L, active, prev);

        PlannedTenantAllocation t2 = result.get(1);
        PlannedTenantAllocation t3 = result.get(2);
        assertThat(t2.tenantId()).isEqualTo("002");
        assertThat(t2.estimated()).isFalse();
        assertThat(t2.potentialBasis()).isEqualTo(0L);
        assertThat(t3.tenantId()).isEqualTo("003");
        assertThat(t3.estimated()).isTrue();
        assertThat(t3.potentialBasis()).isEqualTo(500_000L);
    }

    @Test
    @DisplayName("F-MIL-10 단일 지자체는 10%·90% 합산 뒤 최종 배정액에서 한 번만 버려 101P가 손실 없이 101P로 배정된다")
    void singleTenantPreservesExactLimitWithoutIntermediateTruncation() {
        List<ActiveTenantStationCount> active = List.of(new ActiveTenantStationCount("001", 1));
        List<PreviousMonthPotential> prev = List.of(new PreviousMonthPotential("001", 1, 1L));

        List<PlannedTenantAllocation> result = MonthlyAllocationCalculator.calculate(101L, active, prev);
        assertThat(result).hasSize(1);
        assertThat(result.getFirst().plannedAmount()).isEqualTo(101L);
    }
}
