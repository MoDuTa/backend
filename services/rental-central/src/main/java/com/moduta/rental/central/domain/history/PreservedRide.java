package com.moduta.rental.central.domain.history;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 철거 전에 지역 rental이 넘긴 대여나 이관 대여의 상세(API-RNT-52) */
@Getter
@Builder(toBuilder = true)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PreservedRide {
    private final String rideId;
    /** 없으면 회원 연결 없이 저장한다 */
    private final @Nullable String userId;

    private final String bikeNo;
    private final OffsetDateTime startedAt;
    /** 이관 대여는 없다 */
    private final @Nullable OffsetDateTime dueAt;

    private final OffsetDateTime endedAt;
    private final String rentStationId;
    private final @Nullable String returnStationId;
    private final @Nullable String rentStationName;
    private final @Nullable String returnStationName;
    private final EndReason endReason;
    /** 이관 대여는 없다 */
    private final @Nullable Boolean lateReturn;
    /** 요금 미확정과 이관 대여는 0이다 */
    private final int feeRevision;

    private final @Nullable Integer feeAmount;
    private final @Nullable String legacyFeeUnit;
    private final List<RideFeeRevision> fees;
    private final List<RideReport> reports;
    /** 원본의 보존 만료 시각 */
    private final OffsetDateTime retainUntil;

    public PreservedRide withoutUser() {
        return toBuilder().userId(null).build();
    }
}
