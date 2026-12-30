package com.moduta.rental.regional.application.ride.dto;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 시민 본인의 진행 중 대여.
 *
 * @param remainingSeconds 반납 예정 시각까지 남은 시간. 연체면 0
 * @param estimatedOverFee 지금 반납하면 나올 초과 요금. 연체가 아니거나 고정한 요금 항목이 없으면 null
 * @param theftConvertAt 도난 전환 예정 시각. 도난 보류 중이거나 고정한 요금 항목이 없으면 null
 * @param canReport 신고할 수 있는지. 처리 전 신고가 있으면 종류와 상관없이 같은 대여를 다시 신고할 수 없다
 */
public record GetMyActiveRentalResult(
        String rentalId,
        String tenantId,
        String bikeNo,
        RentalStatus status,
        UsageStatus usageStatus,
        OffsetDateTime startedAt,
        OffsetDateTime dueAt,
        long remainingSeconds,
        @Nullable Integer estimatedOverFee,
        @Nullable OffsetDateTime theftConvertAt,
        boolean isTheftHold,
        boolean canReport) {}
