package com.moduta.mileage.api.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.mileage.api.central.dto.CentralMileageSummaryResponse;
import com.moduta.mileage.api.central.mapper.CentralSummaryApiMapper;
import com.moduta.mileage.application.query.GetCentralMileageSummary;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API-MIL-10 중앙 정책 효과용 마일리지 집계 컨트롤러. */
@RestController
@RequestMapping("/central/mileage")
@RequiredArgsConstructor
public class CentralSummaryController {

    private final GetCentralMileageSummary getCentralMileageSummary;
    private final CentralSummaryApiMapper mapper;

    /** API-MIL-10 중앙 정책 효과용 마일리지 집계. */
    @GetMapping("/summary")
    public ApiResponse<CentralMileageSummaryResponse> getSummary(
            @RequestParam String from,
            @RequestParam String to,
            @RequestParam(required = false) @Nullable String tenantId) {
        GetCentralMileageSummary.Result result = getCentralMileageSummary.execute(from, to, tenantId);
        return ApiResponse.of(mapper.toSummaryResponse(result));
    }
}
