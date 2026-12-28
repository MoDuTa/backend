package com.moduta.mileage.domain.budget;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-MIL-10 월 배정 계획의 지자체별 배정액과 저장 여부(month_plan_tenant 테이블). */
@Getter
@Entity
@Table(name = "month_plan_tenant")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MonthPlanTenant {

    @EmbeddedId
    private TenantMonthId id;

    @Column(name = "planned_amount", nullable = false)
    private long plannedAmount;

    @Column(name = "station_count", nullable = false)
    private int stationCount;

    @Column(name = "potential_basis", nullable = false)
    private long potentialBasis;

    @Column(name = "is_estimated", nullable = false)
    private boolean estimated;

    @Column(name = "is_saved", nullable = false)
    private boolean saved;

    @Column(name = "saved_at")
    private @Nullable Instant savedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private @Nullable Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private @Nullable Instant updatedAt;

    public static MonthPlanTenant create(
            LocalDate targetMonth,
            String tenantId,
            long plannedAmount,
            int stationCount,
            long potentialBasis,
            boolean estimated) {
        MonthPlanTenant row = new MonthPlanTenant();
        row.id = new TenantMonthId(targetMonth, tenantId);
        row.plannedAmount = plannedAmount;
        row.stationCount = stationCount;
        row.potentialBasis = potentialBasis;
        row.estimated = estimated;
        row.saved = false;
        row.savedAt = null;
        return row;
    }

    public LocalDate targetMonth() {
        return id.getTargetMonth();
    }

    public String tenantId() {
        return id.getTenantId();
    }
}
