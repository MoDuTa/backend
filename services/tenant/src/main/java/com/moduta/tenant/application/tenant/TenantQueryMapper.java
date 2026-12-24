package com.moduta.tenant.application.tenant;

import com.moduta.tenant.application.tenant.dto.*;
import com.moduta.tenant.domain.tenant.TenantQueries.*;
import org.mapstruct.Mapper;

/** F-TNT-08 지자체 목록·상세, F-TNT-10 선택·지도 목록, F-TNT-15 기본 정보 조회 */
@Mapper(nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface TenantQueryMapper {
    Search search(ListTenantsCommand command);

    TenantSummaryResult summary(Summary value);

    TenantInfoResult info(Info value);

    TenantOptionResult option(Option value);

    MapBoundsResult bounds(Bounds value);
}
