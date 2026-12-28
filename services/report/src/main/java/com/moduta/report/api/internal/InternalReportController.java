package com.moduta.report.api.internal;

import static com.moduta.common.core.service.ServiceModule.FIELD_OPS;
import static com.moduta.common.core.service.ServiceModule.TENANT;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.report.api.internal.dto.CleanupCheckResponse;
import com.moduta.report.api.internal.dto.RecoveryEligibilityResponse;
import com.moduta.report.api.internal.dto.RecoveryTargetResponse;
import com.moduta.report.api.internal.mapper.InternalReportApiMapper;
import com.moduta.report.application.recovery.CheckRecoveryEligibility;
import com.moduta.report.application.recovery.ListRecoveryTargets;
import com.moduta.report.application.recovery.dto.RecoveryEligibilityResult;
import com.moduta.report.application.recovery.dto.RecoveryTargetListResult;
import com.moduta.report.application.tenant.CheckCleanupStatus;
import com.moduta.report.application.tenant.dto.CleanupCheckResult;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API-RPT-13~15 내부 회수 대상 조회 및 운영 종료 정리 확인 컨트롤러. */
@RestController
@RequestMapping("/internal/report")
@RequiredArgsConstructor
public class InternalReportController {

    private final ListRecoveryTargets listRecoveryTargets;
    private final CheckRecoveryEligibility checkRecoveryEligibility;
    private final CheckCleanupStatus checkCleanupStatus;
    private final InternalReportApiMapper mapper;

    /** API-RPT-13 회수 필요 신고 목록. */
    @AllowedCallers(FIELD_OPS)
    @GetMapping("/recovery-targets")
    public PageResponse<RecoveryTargetResponse> listRecoveryTargets(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable Integer size) {
        RecoveryTargetListResult result = listRecoveryTargets.execute(cursor, size);
        return PageResponse.of(
                mapper.toRecoveryTargetResponses(result.getItems()), result.getNextCursor(), result.getSize());
    }

    /** API-RPT-14 회수 배정 전 단건 검증. */
    @AllowedCallers(FIELD_OPS)
    @GetMapping("/reports/{reportId}/recovery-eligibility")
    public ApiResponse<RecoveryEligibilityResponse> checkRecoveryEligibility(@PathVariable String reportId) {
        RecoveryEligibilityResult result = checkRecoveryEligibility.execute(reportId);
        return ApiResponse.of(mapper.toRecoveryEligibilityResponse(result));
    }

    /** API-RPT-15 운영 종료 정리 확인. */
    @AllowedCallers(TENANT)
    @GetMapping("/cleanup-checks")
    public ApiResponse<CleanupCheckResponse> checkCleanupStatus(@RequestParam long endAppliedNo) {
        CleanupCheckResult result = checkCleanupStatus.execute(endAppliedNo);
        return ApiResponse.of(mapper.toCleanupCheckResponse(result));
    }
}
