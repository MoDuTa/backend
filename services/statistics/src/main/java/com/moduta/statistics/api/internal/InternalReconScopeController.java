package com.moduta.statistics.api.internal;

import static com.moduta.common.core.service.ServiceModule.TENANT;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.statistics.api.internal.dto.ReconScopeResponse;
import com.moduta.statistics.api.internal.mapper.InternalReconScopeApiMapper;
import com.moduta.statistics.application.recon.GetReconScope;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-STT-04 E3 일일 대조의 마감 결과 조회 내부 컨트롤러(API-STT-03). */
@RestController
@RequestMapping("/internal/statistics")
@RequiredArgsConstructor
public class InternalReconScopeController {

    private final GetReconScope getReconScope;
    private final InternalReconScopeApiMapper mapper;

    /** API-STT-03 일일 대조의 마감 결과 조회. */
    @GetMapping("/recon-scopes/{tenantId}")
    @AllowedCallers(TENANT)
    public ApiResponse<ReconScopeResponse> getReconScope(@PathVariable String tenantId) {
        return ApiResponse.of(mapper.toResponse(getReconScope.execute(tenantId)));
    }
}
