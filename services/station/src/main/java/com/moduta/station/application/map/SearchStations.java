package com.moduta.station.application.map;

import static com.moduta.station.application.map.dto.ListPublicStationsResult.POINT_LIMIT;
import static com.moduta.station.domain.StationErrorCode.STN_QUERY_REQUIRED;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.map.dto.ListPublicStationsResult;
import com.moduta.station.domain.station.PublicStationReadRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-STN-01 시민 지도에서 대여소 찾기. API-STN-02 화면 밖을 포함한 관내 이름 검색. */
@Service
@RequiredArgsConstructor
public class SearchStations {
    private final PublicStationReader reader;
    private final PublicStationReadRepository stations;

    public ListPublicStationsResult execute(@Nullable String query) {
        String name = query == null ? "" : query.strip();
        if (name.isEmpty()) throw new BusinessException(STN_QUERY_REQUIRED);
        return reader.read(false, region -> {
            var found = stations.search(name, POINT_LIMIT + 1);
            boolean hasMore = found.size() > POINT_LIMIT;
            return ListPublicStationsResult.builder()
                    .tenantGuide(region.tenantGuide())
                    .hasReturnStation(region.hasReturnStation())
                    .points(reader.points(hasMore ? found.subList(0, POINT_LIMIT) : found, region))
                    .hasMore(hasMore)
                    .build();
        });
    }
}
