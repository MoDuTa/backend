package com.moduta.mileage.domain.budget;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** (target_month, tenant_id) 복합 기본키. */
@Getter
@Embeddable
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantMonthId implements Serializable {

    private static final long serialVersionUID = 1L;

    @Column(name = "target_month", nullable = false)
    private LocalDate targetMonth;

    @Column(name = "tenant_id", length = 3, nullable = false)
    private String tenantId;

    public TenantMonthId(LocalDate targetMonth, String tenantId) {
        this.targetMonth = Objects.requireNonNull(targetMonth);
        this.tenantId = Objects.requireNonNull(tenantId);
    }
}
