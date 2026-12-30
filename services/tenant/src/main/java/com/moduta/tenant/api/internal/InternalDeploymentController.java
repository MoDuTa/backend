package com.moduta.tenant.api.internal;

import static com.moduta.common.core.service.ServiceModule.INFRA;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.tenant.api.internal.dto.DeploymentEligibilityResponse;
import com.moduta.tenant.api.internal.mapper.InternalTenantApiMapper;
import com.moduta.tenant.application.tenant.CheckDeploymentEligibility;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** F-TNT-17 지역 서비스 배포 결과 반영 */
@RestController
@RequiredArgsConstructor
public class InternalDeploymentController {
    private final CheckDeploymentEligibility eligibility;
    private final InternalTenantApiMapper mapper;

    // API-TNT-33 배포 유효성 확인
    @AllowedCallers(INFRA)
    @GetMapping("/internal/tenant/tenants/{tenantId}/deployment-jobs/{jobId}/eligibility")
    public ApiResponse<DeploymentEligibilityResponse> getEligibility(
            @PathVariable String tenantId, @PathVariable String jobId) {
        return ApiResponse.of(mapper.toResponse(eligibility.execute(tenantId, jobId)));
    }
}
