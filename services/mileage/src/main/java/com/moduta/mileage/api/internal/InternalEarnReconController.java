package com.moduta.mileage.api.internal;

import static com.moduta.common.core.service.ServiceModule.TENANT;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.mileage.api.internal.dto.EarnReconScopeResponse;
import com.moduta.mileage.api.internal.mapper.InternalEarnReconApiMapper;
import com.moduta.mileage.application.earn.GetEarnReconScope;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** API-MIL-15 내부 적립 대조의 마감 결과 조회 컨트롤러. */
@RestController
@RequestMapping("/internal/mileage")
@RequiredArgsConstructor
public class InternalEarnReconController {

    private final GetEarnReconScope getEarnReconScope;
    private final InternalEarnReconApiMapper mapper;

    /** API-MIL-15 적립 대조의 마감 결과 조회(호출자: tenant). */
    @AllowedCallers(TENANT)
    @GetMapping("/recon-scopes/{tenantId}")
    public ApiResponse<EarnReconScopeResponse> getReconScope(@PathVariable String tenantId) {
        return ApiResponse.of(mapper.toResponse(getEarnReconScope.execute(tenantId)));
    }
}
