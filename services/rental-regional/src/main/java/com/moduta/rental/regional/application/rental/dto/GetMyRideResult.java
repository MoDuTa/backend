package com.moduta.rental.regional.application.rental.dto;

import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.report.UserReport;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 끝난 대여나 이관 대여의 이용 내역 상세 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetMyRideResult {
    private final String rideId;
    private final String tenantId;
    private final String bikeNo;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime endedAt;
    private final String rentStationId;
    private final @Nullable String returnStationId;
    private final EndReason endReason;
    /** 미확정이면 null이다 */
    private final @Nullable Integer feeAmount;

    private final @Nullable String legacyFeeUnit;
    private final List<UserReport> reports;
}
