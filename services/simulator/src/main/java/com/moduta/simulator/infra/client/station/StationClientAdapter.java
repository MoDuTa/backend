package com.moduta.simulator.infra.client.station;

import com.moduta.common.core.response.PageResponse;
import com.moduta.simulator.application.port.StationPort;
import com.moduta.simulator.application.port.VersionPage;
import com.moduta.simulator.domain.copy.StationSnapshot;
import com.moduta.simulator.infra.client.station.dto.StationSnapshotClientRequest;
import com.moduta.simulator.infra.client.station.dto.StationSnapshotClientResponse;
import com.moduta.simulator.infra.client.station.dto.StationVersionClientResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 지역 station의 사본 대조용 조회(API-STN-15·16). 다른 지자체의 대여소가 섞여 오면 받지 않는다. */
@Component
@RequiredArgsConstructor
class StationClientAdapter implements StationPort {

    private final StationClient client;

    @Override
    public VersionPage listVersions(String tenantId, @Nullable String cursor) {
        PageResponse<StationVersionClientResponse> response = client.listVersions(tenantId, cursor);
        Map<String, Long> versions = new LinkedHashMap<>();
        for (StationVersionClientResponse row : response.data()) {
            @Nullable String stationId = row.getStationId();
            if (stationId == null || !stationId.startsWith(tenantId + "-") || row.getStationVersion() < 1) {
                throw new IllegalArgumentException("대여소의 번호, 소속, 버전이 맞지 않습니다: " + stationId);
            }
            versions.put(stationId, row.getStationVersion());
        }
        return new VersionPage(versions, response.page().nextCursor());
    }

    @Override
    public List<StationSnapshot> getSnapshots(String tenantId, List<String> stationIds) {
        StationSnapshotClientRequest request =
                StationSnapshotClientRequest.builder().stationIds(stationIds).build();
        return client.getSnapshots(tenantId, request).data().stream()
                .map(row -> toSnapshot(tenantId, row))
                .toList();
    }

    private static StationSnapshot toSnapshot(String tenantId, StationSnapshotClientResponse row) {
        if (!tenantId.equals(row.getTenantId())) {
            throw new IllegalArgumentException("다른 지자체의 대여소가 왔습니다: " + row.getStationId());
        }
        return StationSnapshot.of(
                row.getStationId(),
                row.getTenantId(),
                row.getLatitude(),
                row.getLongitude(),
                row.getStatus(),
                row.getRackCount(),
                row.getStationVersion(),
                row.getBeaconIds());
    }
}
