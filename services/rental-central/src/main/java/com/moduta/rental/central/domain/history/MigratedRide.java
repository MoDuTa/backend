package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 기존 서비스에서 옮겨 온 과거 대여 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MigratedRide {
    private final String historyId;
    private final String tenantId;
    private final String userId;
    private final String bikeNo;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime endedAt;
    private final String rentStationId;
    private final String returnStationId;
    private final EndReason endReason;
    /** 기존 서비스의 요금. 원본에 없으면 없고, 단위도 함께 없다 */
    private final @Nullable Integer legacyFee;

    private final @Nullable String legacyFeeUnit;
}
