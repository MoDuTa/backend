package com.moduta.prediction.domain.usage;

import com.moduta.prediction.domain.copy.LocalIds;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 대여나 반납 한 건.
 *
 * @param stationId 대여를 시작한 대여소 또는 반납 대여소
 * @param occurredAt 대여 시작 시각 또는 반납 확정 시각
 */
public record UsageEvent(String rentalId, UsageType type, String stationId, OffsetDateTime occurredAt) {

    /**
     * 받은 값으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static UsageEvent of(
            String tenantId,
            @Nullable String rentalId,
            UsageType type,
            @Nullable String stationId,
            @Nullable OffsetDateTime occurredAt) {
        String checkedId = LocalIds.require(rentalId);
        String checkedStationId = LocalIds.requireStation(tenantId, stationId);
        if (occurredAt == null) {
            throw new IllegalArgumentException("이용 기록의 시각이 없습니다: " + rentalId);
        }
        return new UsageEvent(checkedId, type, checkedStationId, occurredAt);
    }
}
