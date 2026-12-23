package com.moduta.station.application.area.mapper;

import com.moduta.station.application.area.dto.ListAdminAreasResult;
import com.moduta.station.domain.area.AdminArea;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** F-STN-11 사본 대조용 조회. 관할표 조회 결과 변환. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface AdminAreaResultMapper {
    ListAdminAreasResult toResult(AdminArea area);
}
