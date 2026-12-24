package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 콘솔에 보이는 가상 단말의 지금 상태(F-SIM-05). 개인키와 세션 키는 읽지 않는다. */
public record DeviceStatus(
        String deviceId,
        String bikeNo,
        String tenantId,
        String locationType,
        @Nullable String stationId,
        @Nullable Double latitude,
        @Nullable Double longitude,
        String lockState,
        boolean hasSession,
        int pendingEventCount,
        long ackedSeq,
        @Nullable OffsetDateTime lastReportAt,
        String keyFingerprint) {}
