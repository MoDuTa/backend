package com.moduta.rental.regional.application.rental.dto;

import com.moduta.rental.regional.domain.rental.RentalFee;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.report.CorrectionEnd;
import com.moduta.rental.regional.domain.report.LastLock;
import com.moduta.rental.regional.domain.report.UserReport;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 대여·반납 내역 상세.
 *
 * @param hasSessionEndEvidence 기록이 보존 기간이 지나 지워졌을 수 있으면 null이다
 * @param correctionEnd 처리 전 신고가 없거나 보정할 수 없으면 null이다
 */
public record GetRentalResult(
        RentalRecord rental,
        List<RentalFee> fees,
        List<UserReport> reports,
        @Nullable LastLock lastLock,
        @Nullable Boolean hasSessionEndEvidence,
        @Nullable CorrectionEnd correctionEnd) {}
