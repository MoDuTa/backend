package com.moduta.mileage.application.budget;

import com.moduta.mileage.domain.budget.BudgetLedgerRepository.ActiveTenantStationCount;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository.PreviousMonthPotential;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * F-MIL-10 월 배정 계획의 지자체별 배정액 계산기.
 *
 * <p>전국 한도의 10%는 대여소 수 비율, 나머지 90%는 지난달 잠재 지급액 비율(신규 지자체 추정, 기록 없으면 100% 대여소 수 비율)로 나누며 1P 미만은 버린다.
 */
final class MonthlyAllocationCalculator {

    private static final BigInteger TEN = BigInteger.TEN;
    private static final BigInteger NINETY = BigInteger.valueOf(90);
    private static final BigInteger HUNDRED = BigInteger.valueOf(100);

    private MonthlyAllocationCalculator() {}

    static List<PlannedTenantAllocation> calculate(
            long nationalLimit,
            List<ActiveTenantStationCount> activeTenants,
            List<PreviousMonthPotential> previousPlannedPotentials) {
        if (activeTenants.isEmpty()) {
            return List.of();
        }
        long totalStations = 0L;
        for (ActiveTenantStationCount tenant : activeTenants) {
            totalStations += tenant.stationCount();
        }

        // 지난달 월 배정 계획에 있고 예산 행이 존재하는 지자체 집계(잠재 지급액 0P 지자체도 기록 있음으로 인정, F-MIL-10 5단계·D-MIL-16)
        Map<String, PreviousMonthPotential> prevByTenant = new HashMap<>();
        long prevRecordPotentialSum = 0L;
        long prevRecordStationSum = 0L;
        for (PreviousMonthPotential prev : previousPlannedPotentials) {
            prevByTenant.put(prev.tenantId(), prev);
            prevRecordPotentialSum += prev.potentialTotal();
            prevRecordStationSum += prev.stationCount();
        }
        boolean hasPreviousRecords = !prevByTenant.isEmpty() && prevRecordPotentialSum > 0L;

        // 지자체별 잠재 지급액 기준(실적 또는 대여소당 평균 추정)
        List<BasisEntry> entries = new ArrayList<>(activeTenants.size());
        BigInteger totalPotentialBasis = BigInteger.ZERO;
        for (ActiveTenantStationCount tenant : activeTenants) {
            PreviousMonthPotential prev = prevByTenant.get(tenant.tenantId());
            long basis;
            boolean estimated;
            if (prev != null) {
                basis = prev.potentialTotal();
                estimated = false;
            } else if (hasPreviousRecords && prevRecordStationSum > 0L) {
                // 대여소 수 × 지난달 월 배정 계획 지자체의 대여소당 평균 잠재 지급액 (1P 미만 버림)
                basis = BigInteger.valueOf(tenant.stationCount())
                        .multiply(BigInteger.valueOf(prevRecordPotentialSum))
                        .divide(BigInteger.valueOf(prevRecordStationSum))
                        .longValueExact();
                estimated = true;
            } else {
                basis = 0L;
                estimated = false;
            }
            entries.add(new BasisEntry(tenant.tenantId(), tenant.stationCount(), basis, estimated));
            totalPotentialBasis = totalPotentialBasis.add(BigInteger.valueOf(basis));
        }

        boolean usePotentialRatio = hasPreviousRecords && totalPotentialBasis.signum() > 0;
        BigInteger limitBig = BigInteger.valueOf(nationalLimit);
        BigInteger totalStationsBig = BigInteger.valueOf(totalStations);

        List<PlannedTenantAllocation> results = new ArrayList<>(entries.size());
        for (BasisEntry entry : entries) {
            long planned;
            if (nationalLimit <= 0L) {
                planned = 0L;
            } else if (!usePotentialRatio) {
                // 지난달 기록이 없으면 100% 대여소 수 비율
                planned = totalStations == 0L
                        ? 0L
                        : limitBig.multiply(BigInteger.valueOf(entry.stationCount()))
                                .divide(totalStationsBig)
                                .longValueExact();
            } else if (totalStations == 0L) {
                planned = limitBig.multiply(NINETY)
                        .multiply(BigInteger.valueOf(entry.potentialBasis()))
                        .divide(HUNDRED.multiply(totalPotentialBasis))
                        .longValueExact();
            } else {
                // 대여소 몫(10%)과 잠재 지급액 몫(90%)을 정확한 유리수로 합산한 뒤 최종 배정액에서 1P 미만만 한 번 버린다.
                BigInteger stationTerm =
                        TEN.multiply(BigInteger.valueOf(entry.stationCount())).multiply(totalPotentialBasis);
                BigInteger potentialTerm = NINETY.multiply(BigInteger.valueOf(entry.potentialBasis()))
                        .multiply(totalStationsBig);
                BigInteger denominator = HUNDRED.multiply(totalStationsBig).multiply(totalPotentialBasis);
                planned = limitBig.multiply(stationTerm.add(potentialTerm))
                        .divide(denominator)
                        .longValueExact();
            }
            results.add(new PlannedTenantAllocation(
                    entry.tenantId(), planned, entry.stationCount(), entry.potentialBasis(), entry.estimated()));
        }
        return List.copyOf(results);
    }

    private record BasisEntry(String tenantId, int stationCount, long potentialBasis, boolean estimated) {}

    record PlannedTenantAllocation(
            String tenantId, long plannedAmount, int stationCount, long potentialBasis, boolean estimated) {}
}
