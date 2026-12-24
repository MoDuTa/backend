package com.moduta.simulator.infra.client.station.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-STN-16 응답 한 줄. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StationSnapshotClientResponse {
    private @Nullable String stationId;
    private @Nullable String tenantId;
    private long stationVersion;
    private @Nullable Double latitude;
    private @Nullable Double longitude;
    private @Nullable Integer rackCount;
    private @Nullable String status;
    private @Nullable List<String> beaconIds;
}
