package com.moduta.rental.regional.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.regional.api.internal.dto.ApplyBreakdownReportRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyBreakdownReportResponse;
import com.moduta.rental.regional.api.internal.dto.ApplySiteCheckRequest;
import com.moduta.rental.regional.api.internal.dto.ApplySiteCheckResponse;
import com.moduta.rental.regional.api.internal.mapper.InternalReportApiMapper;
import com.moduta.rental.regional.application.report.ApplyBreakdownReport;
import com.moduta.rental.regional.application.report.ApplySiteCheck;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-25 고장 신고·미발견·위치 정정 반영. 같은 지역의 report만 부른다. */
@RestController
@RequestMapping("/internal/rental/bikes/{bikeNo}")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.REPORT)
public class InternalReportController {

    private static final String BIKE_NO = "[0-9]{3}-[0-9]{6}";

    private final ApplyBreakdownReport applyBreakdownReport;
    private final ApplySiteCheck applySiteCheck;
    private final InternalReportApiMapper mapper;

    /** API-RNT-32 고장 신고 반영 */
    @PostMapping("/breakdown-reports")
    public ApiResponse<ApplyBreakdownReportResponse> applyBreakdownReport(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo,
            @Valid @RequestBody ApplyBreakdownReportRequest request) {
        return ApiResponse.of(mapper.toResponse(applyBreakdownReport.execute(mapper.toCommand(bikeNo, request))));
    }

    /** API-RNT-33 미발견·위치 정정 반영 */
    @PostMapping("/site-checks")
    public ApiResponse<ApplySiteCheckResponse> applySiteCheck(
            @PathVariable @Pattern(regexp = BIKE_NO) String bikeNo, @Valid @RequestBody ApplySiteCheckRequest request) {
        return ApiResponse.of(mapper.toResponse(applySiteCheck.execute(mapper.toCommand(bikeNo, request))));
    }
}
