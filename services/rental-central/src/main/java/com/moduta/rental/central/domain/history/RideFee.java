package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 지역 rental이 확정하거나 정정한 요금. 정정하면 종료 내용도 바뀔 수 있어 함께 온다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RideFee {
    private final String rideId;
    private final String tenantId;
    /** 확정 차수. 클수록 새 값이다 */
    private final int feeRevision;

    private final int amount;
    private final OffsetDateTime endedAt;
    private final @Nullable String returnStationId;
    private final EndReason endReason;
}
