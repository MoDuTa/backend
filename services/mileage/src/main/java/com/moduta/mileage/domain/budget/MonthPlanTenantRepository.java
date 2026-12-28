package com.moduta.mileage.domain.budget;

import org.springframework.data.jpa.repository.JpaRepository;

/** F-MIL-02·10 month_plan_tenant 저장소. */
public interface MonthPlanTenantRepository extends JpaRepository<MonthPlanTenant, TenantMonthId> {}
