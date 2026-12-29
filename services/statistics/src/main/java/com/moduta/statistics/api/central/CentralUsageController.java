package com.moduta.statistics.api.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.statistics.api.central.dto.UsageStatisticsResponse;
import com.moduta.statistics.api.central.mapper.CentralUsageApiMapper;
import com.moduta.statistics.application.usage.GetUsageStatistics;
import com.moduta.statistics.application.usage.dto.GetUsageStatisticsCommand;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-STT-01 전국·지자체별 이용 현황 조회 컨트롤러(API-STT-01). */
@RestController
@RequestMapping("/central/statistics")
@RequiredArgsConstructor
public class CentralUsageController {

    private final GetUsageStatistics getUsageStatistics;
    private final CentralUsageApiMapper mapper;

    /** API-STT-01 전국·지자체별 이용 현황 조회. */
    @GetMapping("/usage")
    public ApiResponse<UsageStatisticsResponse> getUsage(
            @RequestParam(required = false) @Nullable String period,
            @RequestParam(required = false) @Nullable String startDate,
            @RequestParam(required = false) @Nullable String endDate,
            @RequestParam(required = false) @Nullable String unit,
            @RequestParam(required = false) @Nullable String tenantId) {
        GetUsageStatisticsCommand command = GetUsageStatisticsCommand.builder()
                .period(period)
                .startDate(startDate)
                .endDate(endDate)
                .unit(unit)
                .tenantId(tenantId)
                .build();
        UsageStatisticsResult result = getUsageStatistics.execute(command);
        return ApiResponse.of(mapper.toResponse(result));
    }
}
