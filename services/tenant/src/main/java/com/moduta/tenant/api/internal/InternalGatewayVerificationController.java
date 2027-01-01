package com.moduta.tenant.api.internal;

import static com.moduta.common.core.service.ServiceModule.INFRA;
import static com.moduta.tenant.domain.TenantError.TNT_SOURCE_UNAVAILABLE;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.tenant.api.internal.dto.GatewayVerificationResponse;
import com.moduta.tenant.api.internal.dto.TeardownApprovalResponse;
import com.moduta.tenant.api.internal.mapper.InternalTenantApiMapper;
import com.moduta.tenant.application.tenant.CheckTeardownApproval;
import com.moduta.tenant.application.tenant.GetGatewayVerification;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;

/** F-TNT-12 정리 확인 */
@RestController
@RequiredArgsConstructor
public class InternalGatewayVerificationController {
    private final GetGatewayVerification verification;
    private final InternalTenantApiMapper mapper;
    private final RentalRefreshAfterResponse refresh;
    private final CheckTeardownApproval approval;

    // API-TNT-34 철거 승인 확인
    @AllowedCallers(INFRA)
    @GetMapping("/internal/tenant/tenants/{tenantId}/teardown-jobs/{jobId}/approval")
    public ApiResponse<TeardownApprovalResponse> getApproval(
            @PathVariable String tenantId,
            @PathVariable String jobId,
            HttpServletRequest request,
            HttpServletResponse httpResponse) {
        httpResponse.setHeader("Cache-Control", "no-store");
        try {
            var result = approval.execute(tenantId, jobId);
            var response = mapper.toResponse(result);
            var observed = result.getRefreshAfterResponse();
            if (observed != null) refresh.schedule(request, observed);
            return ApiResponse.of(response);
        } catch (DataAccessException | TransactionException | JacksonException ex) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
    }

    // API-TNT-35 Gateway 검증 상태 조회
    @AllowedCallers(INFRA)
    @GetMapping("/internal/tenant/tenants/{tenantId}/gateway-verification")
    public ApiResponse<GatewayVerificationResponse> getVerification(
            @PathVariable String tenantId, HttpServletRequest request) {
        try {
            var result = verification.execute(tenantId);
            var response = mapper.toResponse(result);
            var observed = result.getRefreshAfterResponse();
            if (observed != null) refresh.schedule(request, observed);
            return ApiResponse.of(response);
        } catch (DataAccessException | TransactionException ex) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
    }
}
