package com.moduta.rental.regional.api.me.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-10 이용 내역 상세(조회 전환 전) 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetRideResponse {
    private final String rideId;
    private final String tenantId;
    private final String bikeNo;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime endedAt;
    private final String rentStationId;
    private final @Nullable String returnStationId;
    private final String endReason;
    private final @Nullable Integer feeAmount;
    private final @Nullable String legacyFeeUnit;
    private final List<RideReportResponse> reports;
}
