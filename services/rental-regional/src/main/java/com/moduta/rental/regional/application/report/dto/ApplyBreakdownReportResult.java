package com.moduta.rental.regional.application.report.dto;

import com.moduta.rental.regional.domain.request.RejectCode;
import org.jspecify.annotations.Nullable;

/**
 * 고장 신고를 반영한 결과.
 *
 * @param rejectCode 점검을 요청했으면 없다
 * @param setSeq 점검 지정 순번. 거절이면 없다
 */
public record ApplyBreakdownReportResult(
        String reportId,
        @Nullable RejectCode rejectCode,
        @Nullable Long setSeq) {}
