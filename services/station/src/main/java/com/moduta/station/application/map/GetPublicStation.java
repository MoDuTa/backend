package com.moduta.station.application.map;

import static com.moduta.station.domain.StationErrorCode.STN_PUBLIC_STATION_NOT_FOUND;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.map.dto.GetPublicStationResult;
import com.moduta.station.application.map.mapper.PublicStationResultMapper;
import com.moduta.station.domain.station.AdminStationReadRepository;
import com.moduta.station.domain.station.StationIds;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-STN-01 시민 지도에서 대여소 찾기. API-STN-03 공개 대여소 상세. */
@Service
@RequiredArgsConstructor
public class GetPublicStation {
    private final DeploymentNames names;
    private final PublicStationReader reader;
    private final AdminStationReadRepository stations;
    private final PublicStationResultMapper mapper;

    public GetPublicStationResult execute(String stationId) {
        if (!StationIds.isLocal(stationId, names.tenantId().orElseThrow().value())) {
            throw new BusinessException(STN_PUBLIC_STATION_NOT_FOUND);
        }
        return reader.read(true, region -> {
            var station = stations.find(stationId)
                    .filter(row -> "OPERATING".equals(row.status()) || "PAUSED".equals(row.status()))
                    .orElseThrow(() -> new BusinessException(STN_PUBLIC_STATION_NOT_FOUND));
            var point = reader.points(List.of(mapper.toPoint(station)), region).getFirst();
            return mapper.toResult(station, point, region.hasReturnStation());
        });
    }
}
