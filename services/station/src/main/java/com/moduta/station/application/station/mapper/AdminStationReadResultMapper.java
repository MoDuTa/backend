package com.moduta.station.application.station.mapper;

import com.moduta.station.application.station.dto.GetAdminStationResult;
import com.moduta.station.application.station.dto.ListAdminStationsResult;
import com.moduta.station.application.station.dto.StationInventoryResult;
import com.moduta.station.domain.station.AdminStationReadRepository.Detail;
import com.moduta.station.domain.station.AdminStationReadRepository.Summary;
import com.moduta.station.domain.station.StationInventoryView;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueMappingStrategy;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 지점과 재고의 표시 상태를 각각 채운다. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface AdminStationReadResultMapper {
    @Mapping(target = "status", source = "station.status")
    @Mapping(target = "inventory", source = "inventory")
    ListAdminStationsResult.Item toResult(Summary station, StationInventoryView inventory);

    @Mapping(target = "status", source = "station.status")
    @Mapping(target = "inventory", source = "inventory")
    GetAdminStationResult toResult(Detail station, StationInventoryView inventory);

    StationInventoryResult toResult(StationInventoryView inventory);
}
