package com.moduta.billing.api.internal;

import com.moduta.billing.api.internal.dto.QuerySuccessionResultsRequest;
import com.moduta.billing.api.internal.dto.RequestSuccessionRequest;
import com.moduta.billing.api.internal.dto.SuccessionResultResponse;
import com.moduta.billing.api.internal.mapper.InternalSuccessionApiMapper;
import com.moduta.billing.application.succession.QuerySuccessionResults;
import com.moduta.billing.application.succession.RequestSuccession;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.common.web.auth.TrustedRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-BIL-23 이용권 승계. 요청은 지역 integration만, 저장 결과 조회는 tenant도 부른다. */
@RestController
@RequestMapping("/internal/billing")
@RequiredArgsConstructor
public class InternalSuccessionController {

    private final RequestSuccession requestSuccession;
    private final QuerySuccessionResults querySuccessionResults;
    private final InternalSuccessionApiMapper mapper;

    /** API-BIL-24 이용권 승계 요청 */
    @PostMapping("/successions")
    @AllowedCallers(ServiceModule.INTEGRATION)
    public ApiResponse<SuccessionResultResponse> requestSuccession(
            IdempotencyKey key, @Valid @RequestBody RequestSuccessionRequest request, HttpServletRequest http) {
        requireCallerTenant(http);
        if (!key.value().equals(request.getSuccessionRequestId())) {
            throw new BusinessException(BillingErrorCode.BIL_INVALID_INPUT);
        }
        return ApiResponse.of(mapper.toResponse(requestSuccession.execute(mapper.toCommand(request))));
    }

    /** API-BIL-25 승계 저장 결과 조회 */
    @PostMapping("/succession-result-queries")
    @AllowedCallers({ServiceModule.INTEGRATION, ServiceModule.TENANT})
    public ApiResponse<List<SuccessionResultResponse>> querySuccessionResults(
            @Valid @RequestBody QuerySuccessionResultsRequest request, HttpServletRequest http) {
        requireCallerTenant(http);
        return ApiResponse.of(mapper.toResponses(querySuccessionResults.execute(
                Objects.requireNonNull(request.getTenantId()),
                Objects.requireNonNull(request.getSuccessionRequestIds()))));
    }

    /** 본문의 지자체는 {@code X-Tenant-ID}가 있을 때만 대조되므로, 없는 요청은 여기서 거절한다. */
    private static void requireCallerTenant(HttpServletRequest http) {
        @Nullable TrustedRequest trusted = TrustedRequest.find(http);
        if (trusted == null || trusted.tenantId() == null) {
            throw new BusinessException(BillingErrorCode.BIL_FORBIDDEN);
        }
    }
}
