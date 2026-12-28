package com.moduta.simulator.domain.device;

/**
 * 상태 보고를 할 때가 되어 집은 가상 단말.
 *
 * @param bikeNo 집을 때 연결된 자전거
 */
public record DueReport(String deviceId, String bikeNo) {}
