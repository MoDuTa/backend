package com.moduta.rental.regional.application.report.dto;

import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult.BikeState;
import com.moduta.rental.regional.application.report.dto.RentalChange.FeeState;
import com.moduta.rental.regional.application.report.dto.RentalChange.RentalState;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 신고를 처리한 결과.
 *
 * @param reportStatus 처리한 뒤의 신고 상태
 * @param acceptedDecisionId 이미 처리된 신고라 거절했을 때, 받아들인 결정 이력 번호
 * @param acceptedResolution 이미 처리된 신고라 거절했을 때, 받아들인 처리 방식
 * @param rental 처리한 뒤의 대여. 거절했으면 사유에 따라 지금 상태이거나 null이다
 * @param fee 보정 없이 닫았거나 거절했거나 요금 미확정이면 null
 * @param bike 처리한 뒤의 자전거. 거절했으면 사유에 따라 지금 상태이거나 null이다
 * @param resolvedAt 거절했으면 null
 */
public record ResolveUserReportResult(
        String reportId,
        String decisionId,
        Outcome outcome,
        @Nullable RejectCode rejectCode,
        String reportStatus,
        @Nullable String acceptedDecisionId,
        @Nullable String acceptedResolution,
        @Nullable RentalState rental,
        @Nullable FeeState fee,
        @Nullable BikeState bike,
        @Nullable OffsetDateTime resolvedAt) {

    /** 처리한 결과(API-RNT-30 {@code result}) */
    public enum Outcome {
        /** 보정 완료 */
        FIXED,
        /** 요금 정정을 보냄. billing의 반영은 기다리지 않는다 */
        FIX_ACCEPTED,
        /** 보정 없이 종료 */
        CLOSED,
        /** 거절 */
        REJECTED
    }
}
