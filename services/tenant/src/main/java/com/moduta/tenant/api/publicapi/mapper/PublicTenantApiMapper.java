package com.moduta.tenant.api.publicapi.mapper;

import com.moduta.tenant.api.publicapi.dto.*;
import com.moduta.tenant.application.tenant.dto.*;
import org.mapstruct.Mapper;

@Mapper(nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface PublicTenantApiMapper {
    MapBoundsResponse toResponse(MapBoundsResult result);

    TenantOptionResponse toResponse(TenantOptionResult result);
}
