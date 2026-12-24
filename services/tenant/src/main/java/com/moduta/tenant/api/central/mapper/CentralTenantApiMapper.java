package com.moduta.tenant.api.central.mapper;

import com.moduta.tenant.api.central.dto.*;
import com.moduta.tenant.application.tenant.dto.*;
import org.mapstruct.Mapper;

@Mapper(nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface CentralTenantApiMapper {
    TenantSummaryResponse toResponse(TenantSummaryResult result);
}
