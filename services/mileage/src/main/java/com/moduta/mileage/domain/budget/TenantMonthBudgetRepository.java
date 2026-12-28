package com.moduta.mileage.domain.budget;

import org.springframework.data.jpa.repository.JpaRepository;

/** F-MIL-02·10 tenant_month_budget 저장소. */
public interface TenantMonthBudgetRepository extends JpaRepository<TenantMonthBudget, TenantMonthId> {}
