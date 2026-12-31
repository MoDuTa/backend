package com.moduta.rental.regional.infra.client.station;

import com.moduta.rental.regional.application.port.StationNamePort;
import com.moduta.rental.regional.infra.client.station.dto.StationSnapshotClientRequest;
import com.moduta.rental.regional.infra.client.station.dto.StationSnapshotClientResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 철거 전에 보존할 대여소 이름(API-STN-16). 사본 대조와 달리 계약과 다른 줄이 있으면 빼지 않고 실패로 끝낸다. 철거 뒤에는 다시 물을 수 없다. */
@Component
@RequiredArgsConstructor
class StationNameClientAdapter implements StationNamePort {

    private final StationClient client;

    @Override
    public Map<String, String> getNames(List<String> stationIds) {
        Map<String, String> names = new HashMap<>();
        for (StationSnapshotClientResponse row : client.getSnapshots(StationSnapshotClientRequest.builder()
                        .stationIds(stationIds)
                        .build())
                .data()) {
            String stationId = row.getStationId();
            String name = row.getStationName();
            if (stationId == null || name == null || name.isEmpty()) {
                throw new IllegalArgumentException("station이 이름 없는 대여소를 주었습니다: " + stationId);
            }
            names.put(stationId, name);
        }
        return names;
    }
}
