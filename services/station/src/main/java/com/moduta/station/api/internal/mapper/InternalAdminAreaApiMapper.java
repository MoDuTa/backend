package com.moduta.station.api.internal.mapper;

import com.moduta.station.api.internal.dto.ListAdminAreasResponse;
import com.moduta.station.application.area.dto.ListAdminAreasResult;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** F-STN-11 사본 대조용 조회. API-STN-18 응답 변환. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalAdminAreaApiMapper {
    ListAdminAreasResponse toResponse(ListAdminAreasResult result);
}
