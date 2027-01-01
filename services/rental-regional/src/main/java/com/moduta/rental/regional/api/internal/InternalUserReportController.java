package com.moduta.rental.regional.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.regional.api.internal.dto.ApplyReturnFailReportRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyReturnFailReportResponse;
import com.moduta.rental.regional.api.internal.dto.ApplyTheftReportRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyTheftReportResponse;
import com.moduta.rental.regional.api.internal.dto.ApplyUnlockFailReportRequest;
import com.moduta.rental.regional.api.internal.dto.ApplyUnlockFailReportResponse;
import com.moduta.rental.regional.api.internal.dto.ResolveUserReportRequest;
import com.moduta.rental.regional.api.internal.dto.ResolveUserReportResponse;
import com.moduta.rental.regional.api.internal.mapper.InternalUserReportApiMapper;
import com.moduta.rental.regional.application.report.ApplyReturnFailReport;
import com.moduta.rental.regional.application.report.ApplyTheftReport;
import com.moduta.rental.regional.application.report.ApplyUnlockFailReport;
import com.moduta.rental.regional.application.report.ResolveUserReport;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-05·06·07·21 이용자 신고의 반영과 처리. 같은 지역의 report만 부른다. */
@RestController
@RequestMapping("/internal/rental")
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.REPORT)
public class InternalUserReportController {

    private final ApplyUnlockFailReport applyUnlockFailReport;
    private final ApplyReturnFailReport applyReturnFailReport;
    private final ResolveUserReport resolveUserReport;
    private final ApplyTheftReport applyTheftReport;
    private final InternalUserReportApiMapper mapper;

    /** API-RNT-28 잠금 해제 실패 신고 반영 */
    @PostMapping("/user-reports/unlock-failures")
    public ApiResponse<ApplyUnlockFailReportResponse> applyUnlockFailReport(
            @Valid @RequestBody ApplyUnlockFailReportRequest request) {
        return ApiResponse.of(mapper.toUnlockFailResponse(applyUnlockFailReport.execute(mapper.toCommand(request))));
    }

    /** API-RNT-29 반납 확인 실패 신고 반영 */
    @PostMapping("/user-reports/return-failures")
    public ApiResponse<ApplyReturnFailReportResponse> applyReturnFailReport(
            @Valid @RequestBody ApplyReturnFailReportRequest request) {
        return ApiResponse.of(mapper.toReturnFailResponse(applyReturnFailReport.execute(mapper.toCommand(request))));
    }

    /** API-RNT-30 신고 처리 반영 */
    @PostMapping("/user-reports/{reportId}/resolutions")
    public ApiResponse<ResolveUserReportResponse> resolveUserReport(
            @PathVariable @Size(max = 40) String reportId, @Valid @RequestBody ResolveUserReportRequest request) {
        return ApiResponse.of(mapper.toResponse(resolveUserReport.execute(mapper.toCommand(reportId, request))));
    }

    /** API-RNT-31 대여자 도난 신고 반영 */
    @PostMapping("/theft-reports")
    public ApiResponse<ApplyTheftReportResponse> applyTheftReport(@Valid @RequestBody ApplyTheftReportRequest request) {
        return ApiResponse.of(mapper.toResponse(applyTheftReport.execute(mapper.toCommand(request))));
    }
}
