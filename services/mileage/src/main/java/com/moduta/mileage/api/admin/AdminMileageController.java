package com.moduta.mileage.api.admin;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.api.admin.dto.AdminMileageSummaryResponse;
import com.moduta.mileage.api.admin.mapper.AdminMileageApiMapper;
import com.moduta.mileage.application.query.GetAdminMileageSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API-MIL-09 지자체 정책 효과용 마일리지 집계 컨트롤러. */
@RestController
@RequestMapping("/admin/mileage")
@RequiredArgsConstructor
public class AdminMileageController {

    private final GetAdminMileageSummary getAdminMileageSummary;
    private final AdminMileageApiMapper mapper;

    /** API-MIL-09 지자체 정책 효과용 마일리지 집계. */
    @GetMapping("/summary")
    public ApiResponse<AdminMileageSummaryResponse> getSummary(
            CurrentUser actor, @RequestParam String from, @RequestParam String to) {
        GetAdminMileageSummary.Result result = getAdminMileageSummary.execute(actor, from, to);
        return ApiResponse.of(mapper.toSummaryResponse(result));
    }
}
