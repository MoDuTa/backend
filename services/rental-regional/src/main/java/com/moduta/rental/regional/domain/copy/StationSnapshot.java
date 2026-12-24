package com.moduta.rental.regional.domain.copy;

import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * station이 알려 준 대여소의 지금 값(EV-STN-01, API-STN-16·17).
 *
 * @param beaconIds 설치된 비콘 전체. 여기에 없는 비콘은 철거된 것이다
 */
public record StationSnapshot(
        String stationId, long version, double latitude, double longitude, String status, List<String> beaconIds) {

    private static final Set<String> STATUSES = Set.of("WAIT_INSTALL", "OPERATING", "PAUSED", "CLOSED");
    private static final int MAX_ID_LENGTH = 40;

    /**
     * 받은 값으로 만든다.
     *
     * @param tenantId 자기 지자체 번호
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static StationSnapshot of(
            String tenantId,
            @Nullable String stationId,
            @Nullable Long version,
            @Nullable Double latitude,
            @Nullable Double longitude,
            @Nullable String status,
            @Nullable List<String> beaconIds) {
        String checkedId = requireVersioned(tenantId, stationId, version);
        if (version == null
                || latitude == null
                || longitude == null
                || !(Math.abs(latitude) <= 90)
                || !(Math.abs(longitude) <= 180)
                || status == null
                || !STATUSES.contains(status)
                || beaconIds == null
                || !beaconIds.stream().allMatch(id -> isLocalId(tenantId, id))) {
            throw new IllegalArgumentException("대여소의 값이 계약과 다릅니다: " + stationId);
        }
        return new StationSnapshot(
                checkedId,
                version,
                latitude,
                longitude,
                status,
                beaconIds.stream().distinct().sorted().toList());
    }

    /** 자기 지자체의 대여소 번호와 1 이상의 버전인지 확인한다. */
    public static String requireVersioned(String tenantId, @Nullable String stationId, @Nullable Long version) {
        if (stationId == null || !isLocalId(tenantId, stationId) || version == null || version < 1) {
            throw new IllegalArgumentException("대여소의 번호, 소속, 버전이 맞지 않습니다: " + stationId);
        }
        return stationId;
    }

    private static boolean isLocalId(String tenantId, @Nullable String id) {
        return id != null && id.length() <= MAX_ID_LENGTH && id.startsWith(tenantId + "-");
    }
}
