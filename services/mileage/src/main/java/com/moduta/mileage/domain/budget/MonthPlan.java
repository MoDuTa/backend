package com.moduta.mileage.domain.budget;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-MIL-10 그달 전국 한도를 한 번 계산한 기록(month_plan 테이블). */
@Getter
@Entity
@Table(name = "month_plan")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MonthPlan {

    @Id
    @Column(name = "target_month", nullable = false)
    private LocalDate targetMonth;

    @Column(name = "fiscal_year", nullable = false)
    private int fiscalYear;

    @Enumerated(EnumType.STRING)
    @Column(name = "plan_status", length = 10, nullable = false)
    private PlanStatus planStatus;

    @Column(name = "remaining_budget")
    private @Nullable Long remainingBudget;

    @Column(name = "remaining_months")
    private @Nullable Integer remainingMonths;

    @Column(name = "national_limit")
    private @Nullable Long nationalLimit;

    @Column(name = "rule_id", length = 40)
    private @Nullable String ruleId;

    @Column(name = "no_budget_at")
    private @Nullable Instant noBudgetAt;

    @Column(name = "planned_at")
    private @Nullable Instant plannedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    public static MonthPlan planned(
            LocalDate targetMonth,
            long remainingBudget,
            int remainingMonths,
            long nationalLimit,
            String ruleId,
            Instant plannedAt) {
        MonthPlan plan = new MonthPlan();
        plan.targetMonth = Objects.requireNonNull(targetMonth);
        plan.fiscalYear = targetMonth.getYear();
        plan.planStatus = PlanStatus.PLANNED;
        plan.remainingBudget = remainingBudget;
        plan.remainingMonths = remainingMonths;
        plan.nationalLimit = nationalLimit;
        plan.ruleId = Objects.requireNonNull(ruleId);
        plan.plannedAt = Objects.requireNonNull(plannedAt).truncatedTo(ChronoUnit.MICROS);
        return plan;
    }

    /** NO_BUDGET 상태에서 총예산 최초 등록 후 PLANNED로 전환한다(no_budget_at은 유지). */
    public void transitionToPlanned(
            long remainingBudget, int remainingMonths, long nationalLimit, String ruleId, Instant plannedAt) {
        this.planStatus = PlanStatus.PLANNED;
        this.remainingBudget = remainingBudget;
        this.remainingMonths = remainingMonths;
        this.nationalLimit = nationalLimit;
        this.ruleId = Objects.requireNonNull(ruleId);
        this.plannedAt = Objects.requireNonNull(plannedAt).truncatedTo(ChronoUnit.MICROS);
    }
}
