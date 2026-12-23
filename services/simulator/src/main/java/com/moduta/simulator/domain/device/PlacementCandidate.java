package com.moduta.simulator.domain.device;

/**
 * 놓으려고 잠근 가상 단말.
 *
 * @param isPlaceable 잠겨 있고 세션이 없는지. 재부팅으로 세션 키를 버린 세션도 대여 중일 수 있어 세션으로 본다
 */
public record PlacementCandidate(String deviceId, String bikeNo, boolean isPlaceable) {}
