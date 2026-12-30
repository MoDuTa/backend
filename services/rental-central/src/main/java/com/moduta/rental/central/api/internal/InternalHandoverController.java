package com.moduta.rental.central.api.internal;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.rental.central.api.internal.dto.GetHandoverVerificationResponse;
import com.moduta.rental.central.api.internal.mapper.InternalHandoverApiMapper;
import com.moduta.rental.central.application.history.GetHandoverVerification;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-34 중앙 이용 내역 반영(철거 전 상세 보존과 조회 전환). 호출자가 API마다 다르다. */
@RestController
@RequestMapping("/internal/rental-history/handovers/{prevTenantId}")
@RequiredArgsConstructor
public class InternalHandoverController {

    private final GetHandoverVerification getHandoverVerification;
    private final InternalHandoverApiMapper mapper;

    /** API-RNT-55 인수 검증 결과 조회 */
    @GetMapping
    @AllowedCallers(ServiceModule.TENANT)
    public ApiResponse<GetHandoverVerificationResponse> getHandoverVerification(@PathVariable TenantId prevTenantId) {
        return ApiResponse.of(mapper.toResponse(getHandoverVerification.execute(prevTenantId)));
    }
}
