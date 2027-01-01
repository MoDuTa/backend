package com.moduta.rental.regional.application.report;

import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.report.CorrectionEvidence;
import com.moduta.rental.regional.domain.report.LastLock;
import com.moduta.rental.regional.domain.report.Resolution;
import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 대여가 있는 신고를 보정할 수 있는지와 종료 시각(F-RNT-07 E2·E4·E5, S3 관리자 보정의 종료 시각). 보정 없이 종료는 보지 않는다.
 *
 * @param isRidingNow 자전거가 이 대여로 지금 대여 중인지. 임시잠금은 아니다
 * @param checkedAt 관리자의 현장 확인 시각
 */
record ResolutionRules(
        UserReport report,
        Resolution resolution,
        Rental rental,
        boolean isRidingNow,
        CorrectionEvidence evidence,
        @Nullable OffsetDateTime checkedAt) {

    /** 그 종류의 신고에 쓸 수 있는 처리 방식인지. 대여 상태는 보지 않는다. */
    static boolean isApplicable(UserReport report, Resolution resolution) {
        return switch (resolution) {
            case RETURN_FIX, NO_FIX -> true;
            case NO_CHARGE_END ->
                report.reportType() == ReportType.UNLOCK_FAIL && !CorrectionEvidence.isTemporaryLockReport(report);
            case END_AND_CHECK -> CorrectionEvidence.isTemporaryLockReport(report);
        };
    }

    /** 먼저 맞는 거절 사유 하나. 보정할 수 있으면 null이다. */
    @Nullable
    RejectCode check() {
        if (rental.isEnded() && !isTheftConverted()) {
            return RejectCode.RENTAL_ENDED;
        }
        if (!isAllowedNow()) {
            return RejectCode.RESOLUTION_NOT_ALLOWED;
        }
        return isInUse() ? RejectCode.RENTAL_IN_USE : null;
    }

    boolean isTheftConverted() {
        return rental.endReason() == EndReason.THEFT_CONVERTED;
    }

    private boolean isAllowedNow() {
        return switch (resolution) {
            // 임시잠금인 채로 안 풀리면 반납한 것이 아니므로 종료 후 점검으로 처리한다
            case RETURN_FIX -> isRidingNow || !CorrectionEvidence.isTemporaryLockReport(report);
            case NO_CHARGE_END -> !evidence.hasRiddenAfter(report.reportedAt());
            case END_AND_CHECK, NO_FIX -> true;
        };
    }

    /** 지금 대여 중이라 언제 끝났는지 정할 수 없는지 */
    private boolean isInUse() {
        if (!isRidingNow) {
            return false;
        }
        return switch (resolution) {
            case RETURN_FIX -> evidence.needsSiteCheck(report) && !isCheckedAfterRide();
            case END_AND_CHECK -> evidence.isReopenedAfter(report.reportedAt());
            case NO_CHARGE_END, NO_FIX -> false;
        };
    }

    /** 현장 확인 시각이 신고와 마지막으로 풀린 시각보다 모두 뒤인지 */
    private boolean isCheckedAfterRide() {
        @Nullable OffsetDateTime unlockedAt = evidence.lastUnlockedAt();
        return checkedAt != null
                && checkedAt.isAfter(report.reportedAt())
                && (unlockedAt == null || checkedAt.isAfter(unlockedAt));
    }

    /** 보정으로 끝나는 시각. 대여를 시작하기 전이면 시작 시각이다(D-RNT-183). */
    OffsetDateTime endedAt() {
        OffsetDateTime time = findEndedAt();
        return time.isBefore(rental.startedAt()) ? rental.startedAt() : time;
    }

    private OffsetDateTime findEndedAt() {
        return switch (resolution) {
            case RETURN_FIX ->
                isRidingNow && evidence.needsSiteCheck(report)
                        ? Objects.requireNonNull(checkedAt)
                        : lockedAtOr(evidence.findKeptLock());
            case END_AND_CHECK -> lockedAtOr(evidence.findRelock(report.reportedAt()));
            case NO_CHARGE_END -> report.reportedAt();
            case NO_FIX -> throw new IllegalStateException("보정 없이 종료는 대여를 끝내지 않습니다");
        };
    }

    private OffsetDateTime lockedAtOr(@Nullable LastLock lock) {
        return lock == null ? report.reportedAt() : lock.lockedAt();
    }
}
