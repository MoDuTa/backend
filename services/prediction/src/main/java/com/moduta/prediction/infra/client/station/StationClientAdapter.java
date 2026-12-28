package com.moduta.prediction.infra.client.station;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.response.PageResponse;
import com.moduta.prediction.application.port.StationPort;
import com.moduta.prediction.application.port.VersionPage;
import com.moduta.prediction.domain.copy.LocalIds;
import com.moduta.prediction.domain.copy.StationSnapshot;
import com.moduta.prediction.infra.client.station.dto.StationSnapshotClientRequest;
import com.moduta.prediction.infra.client.station.dto.StationSnapshotClientResponse;
import com.moduta.prediction.infra.client.station.dto.StationVersionClientResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 같은 지역 station의 사본 대조용 조회(API-STN-15·16). 다른 지자체의 대여소나 계약과 다른 값은 그 줄만 뺀다(F-PRD-07 E2). */
@Slf4j
@Component
@RequiredArgsConstructor
class StationClientAdapter implements StationPort {

    private final StationClient client;
    private final DeploymentNames names;

    @Override
    public VersionPage listVersions(@Nullable String cursor) {
        PageResponse<StationVersionClientResponse> response = client.listVersions(cursor);
        Map<String, Long> versions = new LinkedHashMap<>();
        int rejectedCount = readRows(
                response.data(),
                row -> versions.put(
                        LocalIds.requireStation(tenantId(), row.getStationId()),
                        StationSnapshot.requireVersion(row.getStationVersion())));
        return new VersionPage(versions, response.page().nextCursor(), rejectedCount);
    }

    @Override
    public List<StationSnapshot> getSnapshots(List<String> stationIds) {
        PageResponse<StationSnapshotClientResponse> response = client.getSnapshots(
                StationSnapshotClientRequest.builder().stationIds(stationIds).build());
        List<StationSnapshot> snapshots = new ArrayList<>();
        readRows(response.data(), row -> snapshots.add(toSnapshot(row)));
        return snapshots;
    }

    private StationSnapshot toSnapshot(StationSnapshotClientResponse row) {
        if (!tenantId().equals(row.getTenantId())) {
            throw new IllegalArgumentException("다른 지자체의 대여소가 왔습니다: " + row.getStationId());
        }
        return StationSnapshot.of(
                tenantId(),
                row.getStationId(),
                row.getStationVersion(),
                row.getStationName(),
                row.getChangedAt(),
                row.getLatitude(),
                row.getLongitude(),
                row.getRackCount(),
                row.getStatus());
    }

    /** 한 줄 때문에 나머지 사본까지 맞추지 못하는 것을 막는다. 뺀 줄의 수를 돌려준다. */
    private static <R> int readRows(List<? extends @Nullable R> rows, Consumer<R> read) {
        int rejectedCount = 0;
        for (@Nullable R row : rows) {
            try {
                if (row == null) {
                    throw new IllegalArgumentException("빈 줄이 왔습니다");
                }
                read.accept(row);
            } catch (IllegalArgumentException e) {
                log.warn("station이 준 값이 계약과 달라 그 줄만 뺍니다: {}", e.getMessage());
                rejectedCount++;
            }
        }
        return rejectedCount;
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
