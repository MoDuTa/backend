package com.moduta.rental.central.application.history.dto;

import com.moduta.rental.central.domain.history.DetailSource;
import com.moduta.rental.central.domain.history.EndReason;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 시민에게 보여 주는 이용 내역 한 건. 1년이 지난 대여는 번호, 시각, 요금만 있다(D-RNT-197). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MyRideResult {
    private final String rideId;
    private final String tenantId;
    private final @Nullable String bikeNo;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime endedAt;
    private final @Nullable String rentStationId;
    private final @Nullable String returnStationId;
    private final @Nullable EndReason endReason;
    private final @Nullable Integer feeAmount;
    private final @Nullable String legacyFeeUnit;
    private final @Nullable DetailSource detailSource;
}
