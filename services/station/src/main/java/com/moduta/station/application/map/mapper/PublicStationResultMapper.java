package com.moduta.station.application.map.mapper;

import com.moduta.station.application.map.dto.GetPublicStationResult;
import com.moduta.station.application.map.dto.ListPublicStationsResult;
import com.moduta.station.application.station.dto.StationInventoryResult;
import com.moduta.station.domain.station.AdminStationReadRepository.Detail;
import com.moduta.station.domain.station.PublicStationReadRepository.Cluster;
import com.moduta.station.domain.station.PublicStationReadRepository.Point;
import com.moduta.station.domain.station.PublicStationReadRepository.Region;
import com.moduta.station.domain.station.StationInventoryView;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueMappingStrategy;

/** F-STN-01 시민 지도에서 대여소 찾기. 지역 안내와 지점·재고를 조합한다. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface PublicStationResultMapper {
    @Mapping(target = "status", source = "station.status")
    @Mapping(target = "inventory", source = "inventory")
    @Mapping(target = "returnAllowed", expression = "java(station.isReturnAllowed())")
    ListPublicStationsResult.Point toResult(Point station, Region region, StationInventoryView inventory);

    StationInventoryResult toResult(StationInventoryView inventory);

    ListPublicStationsResult.Cluster toResult(Cluster cluster);

    default Point toPoint(Detail detail) {
        return new Point(
                detail.stationId(), detail.stationName(), detail.status(), detail.latitude(), detail.longitude());
    }

    GetPublicStationResult toResult(Detail station, ListPublicStationsResult.Point point, boolean hasReturnStation);
}
