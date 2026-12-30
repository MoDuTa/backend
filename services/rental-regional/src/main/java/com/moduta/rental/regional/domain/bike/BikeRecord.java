package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 조회에 쓰는 자전거 한 대의 이용 상태와 마지막 위치 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BikeRecord {
    private final String bikeNo;
    private final UsageStatus usageStatus;
    /** 미회수일 때만 있다 */
    private final @Nullable UnrecoveredReason unrecoveredReason;

    private final @Nullable String currentStationId;
    private final @Nullable Double lastLatitude;
    private final @Nullable Double lastLongitude;
    private final @Nullable OffsetDateTime locatedAt;
    private final boolean signalLost;
    private final @Nullable OffsetDateTime lteReceivedAt;
    private final boolean longUnrecovered;
    /** bike가 아직 반영하지 않은 사용 제한 지정이 있는지 */
    private final boolean pendingRestriction;
}
