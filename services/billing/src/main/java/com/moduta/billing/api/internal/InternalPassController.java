package com.moduta.billing.api.internal;

import com.moduta.billing.api.internal.dto.CheckRentalEligibilityResponse;
import com.moduta.billing.api.internal.dto.GetPassUsageResponse;
import com.moduta.billing.api.internal.dto.MarkPassUsageRequest;
import com.moduta.billing.api.internal.dto.MarkPassUsageResponse;
import com.moduta.billing.api.internal.mapper.InternalPassApiMapper;
import com.moduta.billing.application.pass.CheckRentalEligibility;
import com.moduta.billing.application.pass.GetPassUsage;
import com.moduta.billing.application.pass.MarkPassUsage;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.common.web.auth.TrustedRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-BIL-10 대여 자격 사전 확인, F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시. 지역 rental만 부른다. */
@RestController
@RequestMapping("/internal/billing")
@AllowedCallers(ServiceModule.RENTAL_REGIONAL)
@RequiredArgsConstructor
public class InternalPassController {

    private final CheckRentalEligibility checkRentalEligibility;
    private final MarkPassUsage markPassUsage;
    private final GetPassUsage getPassUsage;
    private final InternalPassApiMapper mapper;

    /** API-BIL-20 대여 자격 사전 확인 */
    @GetMapping("/rental-eligibility")
    public ApiResponse<CheckRentalEligibilityResponse> checkRentalEligibility(
            @RequestParam @NotBlank @Size(max = 40) String userId,
            @RequestParam String tenantId,
            HttpServletRequest http) {
        if (!callerTenantId(http).equals(tenantId)) {
            throw new BusinessException(BillingErrorCode.BIL_FORBIDDEN);
        }
        return ApiResponse.of(mapper.toResponse(checkRentalEligibility.execute(userId, tenantId)));
    }

    /** API-BIL-21 이용권 사용 표시. 다른 지역의 번호를 먼저 차지하지 않게 부른 지역이 발급한 번호만 받는다. */
    @PostMapping("/pass-usages")
    public ApiResponse<MarkPassUsageResponse> markPassUsage(
            IdempotencyKey key, @Valid @RequestBody MarkPassUsageRequest request, HttpServletRequest http) {
        if (!key.value().equals(request.getRentRequestId())) {
            throw new BusinessException(BillingErrorCode.BIL_INVALID_INPUT);
        }
        if (!key.value().startsWith(callerTenantId(http) + "-")) {
            throw new BusinessException(BillingErrorCode.BIL_FORBIDDEN);
        }
        return ApiResponse.of(mapper.toMarkResponse(markPassUsage.execute(mapper.toCommand(request))));
    }

    /** API-BIL-22 사용 표시 진행 결과 확인 */
    @GetMapping("/pass-usages/{rentRequestId}")
    public ApiResponse<GetPassUsageResponse> getPassUsage(
            @PathVariable @Size(max = 40) String rentRequestId, HttpServletRequest http) {
        return ApiResponse.of(mapper.toGetResponse(getPassUsage.execute(rentRequestId, callerTenantId(http))));
    }

    /** 토큰으로 확인한 지역 */
    private static String callerTenantId(HttpServletRequest http) {
        @Nullable TrustedRequest trusted = TrustedRequest.find(http);
        if (trusted == null || trusted.tenantId() == null) {
            throw new BusinessException(BillingErrorCode.BIL_FORBIDDEN);
        }
        return trusted.tenantId().value();
    }
}
