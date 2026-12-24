package com.moduta.rental.regional.infra.client.station;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.response.PageResponse;
import com.moduta.rental.regional.application.port.SnapshotBatch;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.port.VersionPage;
import com.moduta.rental.regional.domain.copy.StationSnapshot;
import com.moduta.rental.regional.infra.client.ContractRows;
import com.moduta.rental.regional.infra.client.station.dto.StationSnapshotClientRequest;
import com.moduta.rental.regional.infra.client.station.dto.StationSnapshotClientResponse;
import com.moduta.rental.regional.infra.client.station.dto.StationVersionClientResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 같은 지역 station의 사본 대조용 조회(API-STN-15·16·17). 다른 지자체의 대여소나 계약과 다른 값은 그 줄만 뺀다. */
@Component
@RequiredArgsConstructor
class StationClientAdapter implements StationPort {

    private final StationClient client;
    private final DeploymentNames names;

    @Override
    public VersionPage listVersions(@Nullable String cursor) {
        PageResponse<StationVersionClientResponse> response = client.listVersions(cursor);
        Map<String, Long> versions = new LinkedHashMap<>();
        int rejectedCount = ContractRows.read(response.data(), row -> {
            @Nullable Long version = row.getStationVersion();
            String stationId = StationSnapshot.requireVersioned(tenantId(), row.getStationId(), version);
            versions.put(stationId, version == null ? 0 : version);
        });
        return new VersionPage(versions, response.page().nextCursor(), rejectedCount);
    }

    @Override
    public SnapshotBatch<StationSnapshot> getSnapshots(List<String> stationIds) {
        return toSnapshots(client.getSnapshots(
                StationSnapshotClientRequest.builder().stationIds(stationIds).build()));
    }

    @Override
    public List<StationSnapshot> findByBeacon(String beaconId) {
        return toSnapshots(client.findByBeacon(beaconId)).snapshots();
    }

    private SnapshotBatch<StationSnapshot> toSnapshots(PageResponse<StationSnapshotClientResponse> response) {
        List<StationSnapshot> snapshots = new ArrayList<>();
        int rejectedCount = ContractRows.read(response.data(), row -> snapshots.add(toSnapshot(row)));
        return new SnapshotBatch<>(snapshots, rejectedCount);
    }

    private StationSnapshot toSnapshot(StationSnapshotClientResponse row) {
        if (!tenantId().equals(row.getTenantId())) {
            throw new IllegalArgumentException("다른 지자체의 대여소가 왔습니다: " + row.getStationId());
        }
        return StationSnapshot.of(
                tenantId(),
                row.getStationId(),
                row.getStationVersion(),
                row.getLatitude(),
                row.getLongitude(),
                row.getStatus(),
                row.getBeaconIds());
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
