package com.moduta.tenant.api.internal.mapper;

import com.moduta.tenant.api.internal.dto.*;
import com.moduta.tenant.application.tenant.dto.*;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;

@Mapper(
        nullValueCheckStrategy = org.mapstruct.NullValueCheckStrategy.ALWAYS,
        nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalTenantApiMapper {
    default OffsetDateTime koreanTime(Instant instant) {
        return instant.atZone(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }

    TenantFlagsResponse toResponse(TenantFlagsResult result);

    ReservationResponse toResponse(ReservationResult result);

    ReservationOutcomeResponse toResponse(ReservationOutcomeResult result);

    TenantStatusResponse toResponse(TenantStatusResult result);

    TenantInfoResponse toResponse(TenantInfoResult result);

    SelectableTenantResponse toResponse(SelectableTenantResult result);

    TenantInfoListResponse toResponse(TenantInfoListResult result);

    SelectableListResponse toResponse(SelectableListResult result);

    DeploymentEligibilityResponse toResponse(DeploymentEligibilityResult result);

    GatewayVerificationResponse toResponse(GatewayVerificationResult result);

    TeardownApprovalResponse toResponse(TeardownApprovalResult result);
}
