package com.moduta.station.api.open.mapper;

import static com.moduta.station.application.map.dto.ListPublicStationsResult.CLUSTER_LIMIT;
import static com.moduta.station.application.map.dto.ListPublicStationsResult.POINT_LIMIT;
import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.api.admin.dto.StationInventoryResponse;
import com.moduta.station.api.open.dto.GetPublicStationResponse;
import com.moduta.station.api.open.dto.PublicStationListResponse;
import com.moduta.station.api.open.dto.PublicStationListResponse.Page;
import com.moduta.station.application.map.dto.GetPublicStationResult;
import com.moduta.station.application.map.dto.GetStationMapCommand;
import com.moduta.station.application.map.dto.ListPublicStationsResult;
import com.moduta.station.application.station.dto.StationInventoryResult;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** F-STN-01 시민 지도에서 대여소 찾기. API-STN-01~03 공개 조회 요청과 응답. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface OpenStationApiMapper {
    default GetStationMapCommand toCommand(
            @Nullable String south, @Nullable String west, @Nullable String north, @Nullable String east) {
        return GetStationMapCommand.builder()
                .south(coordinate(south))
                .west(coordinate(west))
                .north(coordinate(north))
                .east(coordinate(east))
                .build();
    }

    private static BigDecimal coordinate(@Nullable String value) {
        if (value == null) throw new BusinessException(STN_INVALID_INPUT);
        try {
            var number = new BigDecimal(value);
            // 지수 표기로 PostgreSQL numeric이 표현할 수 없는 소수 자릿수를 요청하지 못하게 한다.
            if (number.scale() > 16383 || number.scale() < -131072) throw new BusinessException(STN_INVALID_INPUT);
            return number;
        } catch (NumberFormatException e) {
            throw new BusinessException(STN_INVALID_INPUT);
        }
    }

    default PublicStationListResponse toMapResponse(ListPublicStationsResult result) {
        boolean clusters = !result.getClusters().isEmpty();
        return PublicStationListResponse.builder()
                .data(
                        clusters
                                ? result.getClusters().stream()
                                        .map(this::toCluster)
                                        .toList()
                                : result.getPoints().stream().map(this::toPoint).toList())
                .page(Page.builder()
                        .size(clusters ? CLUSTER_LIMIT : POINT_LIMIT)
                        .mode(clusters ? "CLUSTERS" : "POINTS")
                        .tenantGuide(result.getTenantGuide())
                        .hasReturnStation(result.isHasReturnStation())
                        .build())
                .build();
    }

    default PublicStationListResponse toSearchResponse(ListPublicStationsResult result) {
        return PublicStationListResponse.builder()
                .data(result.getPoints().stream().map(this::toPoint).toList())
                .page(Page.builder()
                        .size(POINT_LIMIT)
                        .hasMore(result.isHasMore())
                        .tenantGuide(result.getTenantGuide())
                        .hasReturnStation(result.isHasReturnStation())
                        .build())
                .build();
    }

    PublicStationListResponse.Point toPoint(ListPublicStationsResult.Point point);

    PublicStationListResponse.Cluster toCluster(ListPublicStationsResult.Cluster cluster);

    StationInventoryResponse toInventory(StationInventoryResult inventory);

    default GetPublicStationResponse toResponse(GetPublicStationResult result) {
        return toDetail(result, result.getPoint());
    }

    GetPublicStationResponse toDetail(GetPublicStationResult result, ListPublicStationsResult.Point point);
}
