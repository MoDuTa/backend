package com.moduta.mileage.domain.budget;

import java.time.LocalDate;
import org.springframework.data.jpa.repository.JpaRepository;

/** F-MIL-02·10 month_plan 저장소. */
public interface MonthPlanRepository extends JpaRepository<MonthPlan, LocalDate> {}
