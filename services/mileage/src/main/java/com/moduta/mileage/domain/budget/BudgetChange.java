package com.moduta.mileage.domain.budget;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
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

/** F-MIL-02·10 총예산과 지자체 월 예산 변경 이력(budget_change 테이블). */
@Getter
@Entity
@Table(name = "budget_change")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BudgetChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "change_seq", nullable = false)
    private @Nullable Long changeSeq;

    @Enumerated(EnumType.STRING)
    @Column(name = "scope", length = 8, nullable = false)
    private BudgetChangeScope scope;

    @Column(name = "fiscal_year", nullable = false)
    private int fiscalYear;

    @Column(name = "target_month")
    private @Nullable LocalDate targetMonth;

    @Column(name = "tenant_id", length = 3)
    private @Nullable String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "change_type", length = 10, nullable = false)
    private BudgetChangeType changeType;

    @Column(name = "before_amount")
    private @Nullable Long beforeAmount;

    @Column(name = "after_amount", nullable = false)
    private long afterAmount;

    @Column(name = "change_reason", length = 300)
    private @Nullable String changeReason;

    @Column(name = "changed_by", length = 40)
    private @Nullable String changedBy;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    private BudgetChange(
            BudgetChangeScope scope,
            int fiscalYear,
            @Nullable LocalDate targetMonth,
            @Nullable String tenantId,
            BudgetChangeType changeType,
            @Nullable Long beforeAmount,
            long afterAmount,
            @Nullable String changeReason,
            @Nullable String changedBy,
            Instant changedAt) {
        this.scope = Objects.requireNonNull(scope);
        this.fiscalYear = fiscalYear;
        this.targetMonth = targetMonth;
        this.tenantId = tenantId;
        this.changeType = Objects.requireNonNull(changeType);
        this.beforeAmount = beforeAmount;
        this.afterAmount = afterAmount;
        this.changeReason = changeReason;
        this.changedBy = changedBy;
        this.changedAt = Objects.requireNonNull(changedAt).truncatedTo(ChronoUnit.MICROS);
    }

    public static BudgetChange annualRegister(
            int fiscalYear, long afterAmount, @Nullable String reason, String changedBy, Instant changedAt) {
        return new BudgetChange(
                BudgetChangeScope.ANNUAL,
                fiscalYear,
                null,
                null,
                BudgetChangeType.REGISTER,
                null,
                afterAmount,
                reason,
                Objects.requireNonNull(changedBy),
                changedAt);
    }

    public static BudgetChange annualChange(
            int fiscalYear,
            long beforeAmount,
            long afterAmount,
            @Nullable String reason,
            String changedBy,
            Instant changedAt) {
        return new BudgetChange(
                BudgetChangeScope.ANNUAL,
                fiscalYear,
                null,
                null,
                BudgetChangeType.CHANGE,
                beforeAmount,
                afterAmount,
                reason,
                Objects.requireNonNull(changedBy),
                changedAt);
    }

    public static BudgetChange monthAuto(LocalDate targetMonth, String tenantId, long afterAmount, Instant changedAt) {
        return new BudgetChange(
                BudgetChangeScope.MONTH,
                targetMonth.getYear(),
                targetMonth,
                Objects.requireNonNull(tenantId),
                BudgetChangeType.AUTO,
                null,
                afterAmount,
                null,
                null,
                changedAt);
    }

    public static BudgetChange monthAdjust(
            LocalDate targetMonth,
            String tenantId,
            @Nullable Long beforeAmount,
            long afterAmount,
            @Nullable String reason,
            String changedBy,
            Instant changedAt) {
        return new BudgetChange(
                BudgetChangeScope.MONTH,
                targetMonth.getYear(),
                targetMonth,
                Objects.requireNonNull(tenantId),
                BudgetChangeType.ADJUST,
                beforeAmount,
                afterAmount,
                reason,
                Objects.requireNonNull(changedBy),
                changedAt);
    }
}
