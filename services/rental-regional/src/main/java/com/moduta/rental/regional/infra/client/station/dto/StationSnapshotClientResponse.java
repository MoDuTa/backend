package com.moduta.rental.regional.infra.client.station.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-STN-16·17 응답 한 줄. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StationSnapshotClientResponse {
    private @Nullable String tenantId;
    private @Nullable String stationId;
    private @Nullable Long stationVersion;
    private @Nullable Double latitude;
    private @Nullable Double longitude;
    private @Nullable String status;
    private @Nullable List<String> beaconIds;
}
