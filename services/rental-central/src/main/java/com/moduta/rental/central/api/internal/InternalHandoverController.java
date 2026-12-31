package com.moduta.rental.central.api.internal;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.common.web.auth.TrustedRequest;
import com.moduta.rental.central.api.internal.dto.GetHandoverVerificationResponse;
import com.moduta.rental.central.api.internal.dto.PreserveRidesRequest;
import com.moduta.rental.central.api.internal.dto.PreserveRidesResponse;
import com.moduta.rental.central.api.internal.dto.RecordHandoverVerificationRequest;
import com.moduta.rental.central.api.internal.dto.RecordHandoverVerificationResponse;
import com.moduta.rental.central.api.internal.dto.SwitchHandoverRequest;
import com.moduta.rental.central.api.internal.dto.SwitchHandoverResponse;
import com.moduta.rental.central.api.internal.mapper.InternalHandoverApiMapper;
import com.moduta.rental.central.application.history.GetHandoverVerification;
import com.moduta.rental.central.application.history.PreserveRides;
import com.moduta.rental.central.application.history.RecordHandoverVerification;
import com.moduta.rental.central.application.history.SwitchHandover;
import com.moduta.rental.central.domain.RentalErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-RNT-34 중앙 이용 내역 반영(철거 전 상세 보존과 조회 전환). 호출자가 API마다 다르다. */
@RestController
@RequestMapping("/internal/rental-history/handovers/{prevTenantId}")
@RequiredArgsConstructor
public class InternalHandoverController {

    private final PreserveRides preserveRides;
    private final RecordHandoverVerification recordHandoverVerification;
    private final SwitchHandover switchHandover;
    private final GetHandoverVerification getHandoverVerification;
    private final InternalHandoverApiMapper mapper;

    /** API-RNT-52 철거 전 상세 보존 */
    @PostMapping("/rides")
    @AllowedCallers(ServiceModule.RENTAL_REGIONAL)
    public ApiResponse<PreserveRidesResponse> preserveRides(
            @PathVariable TenantId prevTenantId,
            @Valid @RequestBody PreserveRidesRequest request,
            HttpServletRequest http) {
        checkOwnTenant(prevTenantId, http);
        return ApiResponse.of(
                mapper.toResponse(preserveRides.execute(mapper.toCommand(prevTenantId.value(), request))));
    }

    /** API-RNT-53 인수 검증 기록 */
    @PostMapping("/verifications")
    @AllowedCallers(ServiceModule.RENTAL_REGIONAL)
    public ApiResponse<RecordHandoverVerificationResponse> recordHandoverVerification(
            @PathVariable TenantId prevTenantId,
            @Valid @RequestBody RecordHandoverVerificationRequest request,
            HttpServletRequest http) {
        checkOwnTenant(prevTenantId, http);
        return ApiResponse.of(
                mapper.toResponse(recordHandoverVerification.execute(mapper.toCommand(prevTenantId.value(), request))));
    }

    /** API-RNT-54 조회 전환 기록 */
    @PostMapping("/switches")
    @AllowedCallers(ServiceModule.RENTAL_REGIONAL)
    public ApiResponse<SwitchHandoverResponse> switchHandover(
            @PathVariable TenantId prevTenantId,
            @Valid @RequestBody SwitchHandoverRequest request,
            HttpServletRequest http) {
        checkOwnTenant(prevTenantId, http);
        String tenantId = prevTenantId.value();
        return ApiResponse.of(
                mapper.toSwitchResponse(tenantId, switchHandover.execute(mapper.toCommand(tenantId, request))));
    }

    /** API-RNT-55 인수 검증 결과 조회 */
    @GetMapping
    @AllowedCallers(ServiceModule.TENANT)
    public ApiResponse<GetHandoverVerificationResponse> getHandoverVerification(@PathVariable TenantId prevTenantId) {
        return ApiResponse.of(mapper.toResponse(getHandoverVerification.execute(prevTenantId)));
    }

    /** 토큰으로 확인한 지역이 자기 지자체의 것만 바꾸는지(API 명세서 1.2) */
    private static void checkOwnTenant(TenantId prevTenantId, HttpServletRequest http) {
        TrustedRequest trusted = TrustedRequest.find(http);
        if (trusted == null || !prevTenantId.equals(trusted.tenantId())) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_MISMATCH);
        }
    }
}
