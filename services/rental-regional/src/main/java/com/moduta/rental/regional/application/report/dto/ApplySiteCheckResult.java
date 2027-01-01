package com.moduta.rental.regional.application.report.dto;

import com.moduta.rental.regional.application.report.dto.ApplySiteCheckCommand.SiteResult;
import com.moduta.rental.regional.domain.bike.BikeUsage;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 미발견이나 위치 정정을 반영한 결과.
 *
 * @param rejectCode 반영했으면 없다
 * @param bike 처리한 뒤의 자전거. 다른 지자체 자전거나 사본에 없는 자전거면 없다
 */
public record ApplySiteCheckResult(
        String decisionId,
        SiteResult siteResult,
        @Nullable RejectCode rejectCode,
        @Nullable BikeState bike) {

    /** @param changedAt 이용 상태나 현재 대여소를 마지막으로 바꿔 저장한 시각 */
    public record BikeState(
            String bikeNo,
            UsageStatus usageStatus,
            @Nullable String unrecoveredReason,
            @Nullable String currentStationId,
            OffsetDateTime changedAt) {

        public static BikeState of(BikeUsage usage) {
            return new BikeState(
                    usage.bikeNo(),
                    usage.status(),
                    usage.unrecoveredReason(),
                    usage.currentStationId(),
                    usage.stateChangedAt());
        }
    }
}
