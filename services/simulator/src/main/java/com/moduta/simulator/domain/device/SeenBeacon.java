package com.moduta.simulator.domain.device;

import java.time.OffsetDateTime;

/** 가상 단말이 인식한 비콘 하나와 그 시각(S2). */
public record SeenBeacon(String tenantId, String beaconId, OffsetDateTime seenAt) {}
