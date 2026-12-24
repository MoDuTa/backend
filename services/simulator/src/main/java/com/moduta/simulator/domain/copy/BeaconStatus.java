package com.moduta.simulator.domain.copy;

/** 가상 비콘(API-SIM-08). */
public record BeaconStatus(String beaconId, String tenantId, String stationId, String status) {}
