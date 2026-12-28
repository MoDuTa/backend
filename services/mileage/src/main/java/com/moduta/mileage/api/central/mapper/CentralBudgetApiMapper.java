package com.moduta.mileage.api.central.mapper;

import com.moduta.mileage.api.central.dto.AdjustTenantMonthBudgetRequest;
import com.moduta.mileage.api.central.dto.AdjustTenantMonthBudgetResponse;
import com.moduta.mileage.api.central.dto.BudgetOverviewResponse;
import com.moduta.mileage.api.central.dto.UpsertAnnualBudgetRequest;
import com.moduta.mileage.api.central.dto.UpsertAnnualBudgetResponse;
import com.moduta.mileage.application.budget.dto.AdjustTenantMonthBudgetCommand;
import com.moduta.mileage.application.budget.dto.AdjustTenantMonthBudgetResult;
import com.moduta.mileage.application.budget.dto.BudgetOverviewResult;
import com.moduta.mileage.application.budget.dto.UpsertAnnualBudgetCommand;
import com.moduta.mileage.application.budget.dto.UpsertAnnualBudgetResult;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-MIL-03~05 마일리지 예산 관리 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface CentralBudgetApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    BudgetOverviewResponse toOverviewResponse(BudgetOverviewResult result);

    AdjustTenantMonthBudgetCommand toAdjustCommand(AdjustTenantMonthBudgetRequest request);

    AdjustTenantMonthBudgetResponse toAdjustResponse(AdjustTenantMonthBudgetResult result);

    UpsertAnnualBudgetCommand toUpsertCommand(UpsertAnnualBudgetRequest request);

    UpsertAnnualBudgetResponse toUpsertResponse(UpsertAnnualBudgetResult result);

    default @Nullable OffsetDateTime toKst(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(KST);
    }

    default String toDecimal(long value) {
        return Long.toString(value);
    }

    default @Nullable String toDecimal(@Nullable Long value) {
        return value == null ? null : Long.toString(value);
    }
}
