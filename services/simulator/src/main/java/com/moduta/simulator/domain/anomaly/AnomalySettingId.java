package com.moduta.simulator.domain.anomaly;

/** 같은 대상에 같은 재현은 한 번만 켜진다. */
public record AnomalySettingId(AnomalyTargetType targetType, String targetId, AnomalyType anomalyType) {}
