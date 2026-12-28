package com.moduta.mileage.application.target;

import com.moduta.mileage.domain.budget.BudgetStatus;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.target.TargetType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;

/** F-MIL-05 AI 제안 지급액 안전 범위 적용과 대여소 대상 판정 계산 도우미. */
final class TargetDecisionSupport {

    static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private TargetDecisionSupport() {}

    static LocalDate currentKstMonth(Instant now) {
        return now.atOffset(KST).toLocalDate().withDayOfMonth(1);
    }

    /**
     * F-MIL-05 2단계: 1P 미만 소수점 버림, 건당 최대 지급 상한 적용, '지급 안 함'·누락·0P·최소 지급 기준 미만은 0P.
     */
    static int applySafetyBounds(boolean paid, @Nullable BigDecimal rawAmount, PayoutRule rule) {
        if (!paid || rawAmount == null) {
            return 0;
        }
        if (rawAmount.signum() <= 0) {
            return 0;
        }
        BigDecimal floored = rawAmount.setScale(0, RoundingMode.FLOOR);
        if (floored.compareTo(BigDecimal.valueOf(rule.getMinPayout())) < 0) {
            return 0;
        }
        BigDecimal maxPayout = BigDecimal.valueOf(rule.getMaxPayout());
        if (floored.compareTo(maxPayout) > 0) {
            return rule.getMaxPayout();
        }
        return floored.intValueExact();
    }

    /**
     * F-MIL-05 3단계: 안전 범위 적용 후 AI 지급액, 지자체 상태 사본, 당월 월 예산 상태로 대여소 대상을 판정한다.
     */
    static Decision decide(
            int aiRentAmount,
            int aiReturnAmount,
            PayoutRule rule,
            @Nullable TenantSnapshotRow snapshot,
            @Nullable TenantMonthBudget budget) {
        if (snapshot == null
                || !Boolean.TRUE.equals(snapshot.earnAllowed())
                || budget == null
                || budget.getStatus() != BudgetStatus.NORMAL) {
            return Decision.NONE;
        }
        long remaining = budget.remaining();
        if (remaining < rule.getMinPayout()) {
            return Decision.NONE;
        }

        int expectedRent = (aiRentAmount >= rule.getMinPayout() && remaining >= aiRentAmount) ? aiRentAmount : 0;
        int expectedReturn =
                (aiReturnAmount >= rule.getMinPayout() && remaining >= aiReturnAmount) ? aiReturnAmount : 0;

        TargetType type;
        if (expectedRent > 0 && expectedReturn > 0) {
            type = TargetType.BOTH;
        } else if (expectedRent > 0) {
            type = TargetType.RENT;
        } else if (expectedReturn > 0) {
            type = TargetType.RETURN;
        } else {
            type = TargetType.NONE;
        }
        return new Decision(type, expectedRent, expectedReturn);
    }

    record Decision(TargetType targetType, int expectedRent, int expectedReturn) {
        static final Decision NONE = new Decision(TargetType.NONE, 0, 0);
    }
}
