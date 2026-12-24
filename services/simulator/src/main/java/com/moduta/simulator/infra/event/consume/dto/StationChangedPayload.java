package com.moduta.simulator.infra.event.consume.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-STN-01 대여소 변경. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StationChangedPayload {
    private @Nullable String tenantId;
    private @Nullable String stationId;
    private long stationVersion;
    private @Nullable Double latitude;
    private @Nullable Double longitude;
    private @Nullable Integer rackCount;
    private @Nullable String status;
    private @Nullable List<String> beaconIds;
}
