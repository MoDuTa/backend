package com.moduta.simulator.api.ops.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-SIM-07 가상 단말 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DeviceResponse {
    private final String deviceId;
    private final String bikeNo;
    private final String tenantId;
    private final String locationType;
    private final @Nullable String stationId;
    private final @Nullable Double latitude;
    private final @Nullable Double longitude;
    private final String lockState;
    private final boolean hasSession;
    private final int pendingEventCount;
    private final long ackedSeq;
    private final @Nullable OffsetDateTime lastReportAt;
    private final List<AnomalyResponse> anomalies;
    private final String keyFingerprint;
}
