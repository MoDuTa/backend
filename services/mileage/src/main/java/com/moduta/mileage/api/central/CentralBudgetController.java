package com.moduta.mileage.api.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.api.central.dto.AdjustTenantMonthBudgetRequest;
import com.moduta.mileage.api.central.dto.AdjustTenantMonthBudgetResponse;
import com.moduta.mileage.api.central.dto.BudgetOverviewResponse;
import com.moduta.mileage.api.central.dto.UpsertAnnualBudgetRequest;
import com.moduta.mileage.api.central.dto.UpsertAnnualBudgetResponse;
import com.moduta.mileage.api.central.mapper.CentralBudgetApiMapper;
import com.moduta.mileage.application.budget.AdjustTenantMonthBudget;
import com.moduta.mileage.application.budget.GetBudgetOverview;
import com.moduta.mileage.application.budget.UpsertAnnualBudget;
import com.moduta.mileage.application.budget.dto.AdjustTenantMonthBudgetResult;
import com.moduta.mileage.application.budget.dto.BudgetOverviewResult;
import com.moduta.mileage.application.budget.dto.UpsertAnnualBudgetResult;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API-MIL-03~05 중앙 마일리지 총예산·지자체 월 예산 관리 컨트롤러. */
@RestController
@RequestMapping("/central/mileage")
@RequiredArgsConstructor
public class CentralBudgetController {

    private final GetBudgetOverview getBudgetOverview;
    private final AdjustTenantMonthBudget adjustTenantMonthBudget;
    private final UpsertAnnualBudget upsertAnnualBudget;
    private final CentralBudgetApiMapper mapper;

    /** API-MIL-03 예산 집행 현황 조회. */
    @GetMapping("/budgets")
    public ApiResponse<BudgetOverviewResponse> getBudgetOverview(
            CurrentUser actor,
            @RequestParam(required = false) @Nullable String fromMonth,
            @RequestParam(required = false) @Nullable String toMonth,
            @RequestParam(required = false) @Nullable String tenantId) {
        BudgetOverviewResult result = getBudgetOverview.execute(actor, fromMonth, toMonth, tenantId);
        return ApiResponse.of(mapper.toOverviewResponse(result));
    }

    /** API-MIL-04 당월 지자체 예산 조정. */
    @PutMapping("/budgets")
    public ApiResponse<AdjustTenantMonthBudgetResponse> adjustTenantMonthBudget(
            CurrentUser actor, @RequestBody AdjustTenantMonthBudgetRequest request) {
        AdjustTenantMonthBudgetResult result = adjustTenantMonthBudget.execute(actor, mapper.toAdjustCommand(request));
        return ApiResponse.of(mapper.toAdjustResponse(result));
    }

    /** API-MIL-05 회계연도 총예산 등록·변경. */
    @PutMapping("/annual-budgets")
    public ApiResponse<UpsertAnnualBudgetResponse> upsertAnnualBudget(
            CurrentUser actor, @RequestBody UpsertAnnualBudgetRequest request) {
        UpsertAnnualBudgetResult result = upsertAnnualBudget.execute(actor, mapper.toUpsertCommand(request));
        return ApiResponse.of(mapper.toUpsertResponse(result));
    }
}
