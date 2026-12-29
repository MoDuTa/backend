package com.moduta.prediction.domain.copy;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * station이 알려 준 대여소의 지금 값(EV-STN-01, API-STN-16).
 *
 * @param rackCount 거치대 수
 * @param name 대여소 이름 원문. 길이를 자르지 않는다
 * @param changedAt 이 버전의 변경 적용 시각
 */
public record StationSnapshot(
        String stationId,
        long version,
        String name,
        OffsetDateTime changedAt,
        BigDecimal latitude,
        BigDecimal longitude,
        int rackCount,
        String status) {

    private static final Set<String> STATUSES = Set.of("WAIT_INSTALL", "OPERATING", "PAUSED", "CLOSED");
    private static final BigDecimal MAX_LATITUDE = BigDecimal.valueOf(90);
    private static final BigDecimal MAX_LONGITUDE = BigDecimal.valueOf(180);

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
            @Nullable String name,
            @Nullable OffsetDateTime changedAt,
            @Nullable BigDecimal latitude,
            @Nullable BigDecimal longitude,
            @Nullable Integer rackCount,
            @Nullable String status) {
        String checkedId = LocalIds.requireStation(tenantId, stationId);
        long checkedVersion = requireVersion(version);
        if (name == null
                || name.isBlank()
                || changedAt == null
                || latitude == null
                || longitude == null
                || latitude.abs().compareTo(MAX_LATITUDE) > 0
                || longitude.abs().compareTo(MAX_LONGITUDE) > 0
                || rackCount == null
                || rackCount < 1
                || status == null
                || !STATUSES.contains(status)) {
            throw new IllegalArgumentException("대여소의 값이 계약과 다릅니다: " + stationId);
        }
        return new StationSnapshot(checkedId, checkedVersion, name, changedAt, latitude, longitude, rackCount, status);
    }

    /** 1 이상의 버전인지 확인한다. */
    public static long requireVersion(@Nullable Long version) {
        if (version == null || version < 1) {
            throw new IllegalArgumentException("대여소의 버전이 계약과 다릅니다: " + version);
        }
        return version;
    }
}
