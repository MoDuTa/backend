package com.moduta.simulator.domain.copy;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * station이 알려 준 대여소의 지금 값(EV-STN-01, API-STN-16).
 *
 * @param capacity 거치대 수
 * @param beaconIds 설치된 비콘 전체. 여기에 없는 비콘은 철거된 것이다
 */
public record StationSnapshot(
        String stationId,
        String tenantId,
        double latitude,
        double longitude,
        String status,
        int capacity,
        long version,
        List<String> beaconIds) {

    private static final Pattern TENANT_ID = Pattern.compile("[0-9]{3}");
    private static final Set<String> STATUSES = Set.of("WAIT_INSTALL", "OPERATING", "PAUSED", "CLOSED");
    private static final int MAX_ID_LENGTH = 40;

    /**
     * 받은 값으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static StationSnapshot of(
            @Nullable String stationId,
            @Nullable String tenantId,
            @Nullable Double latitude,
            @Nullable Double longitude,
            @Nullable String status,
            @Nullable Integer rackCount,
            long version,
            @Nullable List<String> beaconIds) {
        if (stationId == null
                || tenantId == null
                || !TENANT_ID.matcher(tenantId).matches()
                || !isLocalId(stationId, tenantId)
                || version < 1) {
            throw new IllegalArgumentException("대여소의 번호, 소속, 버전이 맞지 않습니다: " + stationId);
        }
        if (latitude == null
                || longitude == null
                || Math.abs(latitude) > 90
                || Math.abs(longitude) > 180
                || status == null
                || !STATUSES.contains(status)
                || rackCount == null
                || rackCount < 0
                || beaconIds == null
                || !beaconIds.stream().allMatch(id -> isLocalId(id, tenantId))) {
            throw new IllegalArgumentException("대여소의 값이 계약과 다릅니다: " + stationId);
        }
        return new StationSnapshot(
                stationId,
                tenantId,
                latitude,
                longitude,
                status,
                rackCount,
                version,
                beaconIds.stream().distinct().sorted().toList());
    }

    private static boolean isLocalId(@Nullable String id, String tenantId) {
        return id != null && id.length() <= MAX_ID_LENGTH && id.startsWith(tenantId + "-");
    }
}
