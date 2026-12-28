package com.moduta.mileage.domain.budget;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-MIL-02·10 회계연도 하나의 총예산과 적립분 소멸 누계(annual_budget 테이블). */
@Getter
@Entity
@Table(name = "annual_budget")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnnualBudget {

    @Id
    @Column(name = "fiscal_year", nullable = false)
    private int fiscalYear;

    @Column(name = "total_budget")
    private @Nullable Long totalBudget;

    @Column(name = "expired_earned_total", nullable = false)
    private long expiredEarnedTotal;

    @Column(name = "registered_at")
    private @Nullable Instant registeredAt;

    @Column(name = "changed_at")
    private @Nullable Instant changedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    public boolean isRegistered() {
        return this.totalBudget != null;
    }

    /** F-MIL-02 A4 최초 총예산 등록. */
    public void register(long totalBudget, Instant now) {
        this.totalBudget = totalBudget;
        this.registeredAt = Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS);
    }

    /** F-MIL-02 A4 총예산 변경. */
    public void change(long totalBudget, Instant now) {
        this.totalBudget = totalBudget;
        this.changedAt = Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS);
    }
}
