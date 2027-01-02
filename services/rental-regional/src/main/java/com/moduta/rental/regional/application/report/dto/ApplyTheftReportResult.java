package com.moduta.rental.regional.application.report.dto;

import com.moduta.rental.regional.application.report.dto.ApplySiteCheckResult.BikeState;
import com.moduta.rental.regional.application.report.dto.RentalChange.FeeState;
import com.moduta.rental.regional.application.report.dto.RentalChange.RentalState;
import com.moduta.rental.regional.domain.request.RejectCode;
import org.jspecify.annotations.Nullable;

/**
 * 대여자 도난 신고를 반영한 결과.
 *
 * @param isCorrection 이미 도난 전환된 대여를 대여자 도난 신고로 정정했는지. 거절했으면 거짓이다
 * @param rejectCode 거절했을 때만 있다
 * @param rental 처리한 뒤의 대여. 이 지자체에 없는 대여면 null
 * @param fee 요금 미확정이면 null
 * @param bike 처리한 뒤의 자전거. 이 지자체에 없는 대여면 null
 */
public record ApplyTheftReportResult(
        String reportId,
        boolean isCorrection,
        @Nullable RejectCode rejectCode,
        @Nullable RentalState rental,
        @Nullable FeeState fee,
        @Nullable BikeState bike) {}
