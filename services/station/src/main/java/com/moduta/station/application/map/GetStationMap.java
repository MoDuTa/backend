package com.moduta.station.application.map;

import static com.moduta.station.application.map.dto.ListPublicStationsResult.POINT_LIMIT;
import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.map.dto.GetStationMapCommand;
import com.moduta.station.application.map.dto.ListPublicStationsResult;
import com.moduta.station.application.map.mapper.PublicStationResultMapper;
import com.moduta.station.domain.station.PublicStationReadRepository;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-STN-01 시민 지도에서 대여소 찾기. API-STN-01 지도 범위 조회. */
@Service
@RequiredArgsConstructor
public class GetStationMap {
    private final PublicStationReader reader;
    private final PublicStationReadRepository stations;
    private final PublicStationResultMapper mapper;

    public ListPublicStationsResult execute(GetStationMapCommand command) {
        BigDecimal south = command.getSouth();
        BigDecimal west = command.getWest();
        BigDecimal north = command.getNorth();
        BigDecimal east = command.getEast();
        if (south.compareTo(north) >= 0
                || west.compareTo(east) >= 0
                || south.compareTo(BigDecimal.valueOf(-90)) < 0
                || north.compareTo(BigDecimal.valueOf(90)) > 0
                || west.compareTo(BigDecimal.valueOf(-180)) < 0
                || east.compareTo(BigDecimal.valueOf(180)) > 0) {
            throw new BusinessException(STN_INVALID_INPUT);
        }
        return reader.read(false, region -> {
            var result = ListPublicStationsResult.builder()
                    .tenantGuide(region.tenantGuide())
                    .hasReturnStation(region.hasReturnStation());
            var found = stations.points(south, west, north, east, POINT_LIMIT + 1);
            if (found.size() <= POINT_LIMIT) {
                return result.points(reader.points(found, region)).build();
            }
            // 501번째 지점은 모드 판별용이다. 집계할 때는 조회 한도를 적용하지 않는다.
            return result.clusters(stations.clusters(south, west, north, east).stream()
                            .map(mapper::toResult)
                            .toList())
                    .build();
        });
    }
}
