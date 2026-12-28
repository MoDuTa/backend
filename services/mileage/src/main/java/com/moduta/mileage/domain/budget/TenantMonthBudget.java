package com.moduta.mileage.domain.budget;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-MIL-02·10 지자체의 그달 배정 예산과 지급·잠재 지급 누계(tenant_month_budget 테이블). */
@Getter
@Entity
@Table(name = "tenant_month_budget")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantMonthBudget {

    @EmbeddedId
    private TenantMonthId id;

    @Column(name = "allocated", nullable = false)
    private long allocated;

    @Enumerated(EnumType.STRING)
    @Column(name = "alloc_type", length = 10, nullable = false)
    private AllocType allocType;

    @Column(name = "paid_total", nullable = false)
    private long paidTotal;

    @Column(name = "potential_total", nullable = false)
    private long potentialTotal;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 10, nullable = false)
    private BudgetStatus status;

    @Column(name = "exhaust_seq", nullable = false)
    private int exhaustSeq;

    @Column(name = "exhausted_at")
    private @Nullable Instant exhaustedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    public static TenantMonthBudget create(
            LocalDate targetMonth, String tenantId, long allocated, AllocType allocType, int minPayout, Instant now) {
        TenantMonthBudget budget = new TenantMonthBudget();
        budget.id = new TenantMonthId(targetMonth, tenantId);
        budget.allocated = allocated;
        budget.allocType = Objects.requireNonNull(allocType);
        budget.paidTotal = 0L;
        budget.potentialTotal = 0L;
        if (allocated < minPayout) {
            budget.status = BudgetStatus.EXHAUSTED;
            budget.exhaustSeq = 1;
            budget.exhaustedAt = Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS);
        } else {
            budget.status = BudgetStatus.NORMAL;
            budget.exhaustSeq = 0;
            budget.exhaustedAt = null;
        }
        return budget;
    }

    /** F-MIL-02 당월 예산 조정 반영. 상태 전환 결과를 돌려준다. */
    public AdjustTransition adjust(long newAllocated, int minPayout, Instant now) {
        BudgetStatus previousStatus = this.status;
        this.allocated = newAllocated;
        this.allocType = AllocType.ADJUSTED;
        long remaining = this.allocated - this.paidTotal;
        if (remaining < minPayout) {
            if (previousStatus == BudgetStatus.NORMAL) {
                this.status = BudgetStatus.EXHAUSTED;
                this.exhaustSeq += 1;
                this.exhaustedAt = Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS);
                return AdjustTransition.BECAME_EXHAUSTED;
            }
            return AdjustTransition.UNCHANGED;
        }
        if (previousStatus == BudgetStatus.EXHAUSTED) {
            this.status = BudgetStatus.NORMAL;
            return AdjustTransition.RESUMED_NORMAL;
        }
        return AdjustTransition.UNCHANGED;
    }

    /**
     * F-MIL-06 반납 완료 적립·잠재 지급액 누적 반영.
     *
     * @return 이번 반영으로 NORMAL에서 EXHAUSTED로 처음 전환되었으면 true
     */
    public boolean applyEarn(long paidDelta, long potentialDelta, int minPayout, Instant now) {
        this.paidTotal += paidDelta;
        this.potentialTotal += potentialDelta;
        if (this.status == BudgetStatus.NORMAL && remaining() < minPayout) {
            this.status = BudgetStatus.EXHAUSTED;
            this.exhaustSeq += 1;
            this.exhaustedAt = Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS);
            return true;
        }
        return false;
    }

    public LocalDate targetMonth() {
        return id.getTargetMonth();
    }

    public String tenantId() {
        return id.getTenantId();
    }

    public long remaining() {
        return allocated - paidTotal;
    }

    public enum AdjustTransition {
        UNCHANGED,
        BECAME_EXHAUSTED,
        RESUMED_NORMAL
    }
}
