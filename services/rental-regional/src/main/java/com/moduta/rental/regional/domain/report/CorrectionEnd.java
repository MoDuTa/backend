package com.moduta.rental.regional.domain.report;

import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * 처리 전 신고를 지금 보정하면 적용될 종료 시각(S3 관리자 보정의 종료 시각, D-RNT-175·177).
 *
 * @param endedAt 적용될 종료 시각. 현장 확인 시각이 필요하면 null이다
 * @param lastUnlockedAt 현장 확인 시각이 필요할 때만 있다. 현장 확인 시각은 이 시각보다 뒤여야 한다
 */
public record CorrectionEnd(
        Basis basis,
        @Nullable OffsetDateTime endedAt,
        @Nullable OffsetDateTime lastUnlockedAt) {

    /** 종료 시각의 근거(API-RNT-14) */
    public enum Basis {
        /** 마지막 잠금 시각 */
        LAST_LOCK,
        /** 신고 시각 */
        REPORTED_AT,
        /** 지금 대여 중이라 현장 확인 시각이 필요함 */
        SITE_CHECK,
        /** 도난 전환된 대여이고 계산한 시각이 전환 시각보다 앞이 아니어서 바뀌지 않음 */
        THEFT_CONVERTED_AT
    }

    /**
     * 신고 종류에 맞는 처리 방식으로 계산한다. 임시잠금이 풀리지 않는다는 신고는 종료 후 점검이고, 그것이 거절될 대여(F-RNT-07 E5)와 그 밖의 신고는 반납 보정이다.
     *
     * @return 도난 전환이 아닌 사유로 이미 끝나 보정할 수 없는 대여(F-RNT-07 E4)면 비어 있다
     */
    public static Optional<CorrectionEnd> of(
            UserReport report, RentalRecord rental, @Nullable LastLock lastLock, List<UnlockRecord> unlocks) {
        if (rental.getEndReason() != null && rental.getEndReason() != EndReason.THEFT_CONVERTED) {
            return Optional.empty();
        }
        OffsetDateTime reportedAt = report.reportedAt();
        @Nullable UnlockRecord lastUnlock = last(unlocks);
        @Nullable LastLock keptLock = lastLock == null || isUnlockedAfter(lastLock, lastUnlock) ? null : lastLock;

        boolean isTemporaryLockReport =
                report.reportType() == ReportType.UNLOCK_FAIL && report.targetType() == TargetType.RENTAL;
        if (isTemporaryLockReport && !(rental.isRidingNow() && isReopened(unlocks, reportedAt))) {
            // 종료 후 점검. 신고 뒤에 다시 잠갔을 때만 마지막 잠금 시각을 쓴다
            boolean isRelocked = keptLock != null && keptLock.lockedAt().isAfter(reportedAt);
            return Optional.of(end(rental, isRelocked ? keptLock : null, reportedAt));
        }
        if (rental.isRidingNow() && needsSiteCheck(report, lastUnlock)) {
            return Optional.of(
                    new CorrectionEnd(Basis.SITE_CHECK, null, lastUnlock == null ? null : lastUnlock.latestKnownAt()));
        }
        return Optional.of(end(rental, keptLock, reportedAt));
    }

    private static boolean isUnlockedAfter(LastLock lock, @Nullable UnlockRecord lastUnlock) {
        return lastUnlock != null && lastUnlock.order().compareTo(lock.order()) > 0;
    }

    /** 마지막으로 임시잠금을 푼 것이 신고 뒤이거나 언제인지 알 수 없는지. 그러면 종료 후 점검은 거절된다(F-RNT-07 E5). */
    private static boolean isReopened(List<UnlockRecord> unlocks, OffsetDateTime reportedAt) {
        @Nullable
        UnlockRecord last =
                last(unlocks.stream().filter(UnlockRecord::isTemporary).toList());
        return last != null && isAfterOrUnknown(last.occurredTo(), reportedAt);
    }

    /** 지금 대여 중인 대여의 반납 보정에 현장 확인 시각이 필요한지. 잠금 해제 실패 신고는 풀린 시각과 상관없이 필요하다(F-RNT-07 E5). */
    private static boolean needsSiteCheck(UserReport report, @Nullable UnlockRecord lastUnlock) {
        return report.reportType() == ReportType.UNLOCK_FAIL
                || (lastUnlock != null && isAfterOrUnknown(lastUnlock.latestKnownAt(), report.reportedAt()));
    }

    private static CorrectionEnd end(RentalRecord rental, @Nullable LastLock lock, OffsetDateTime reportedAt) {
        OffsetDateTime time = lock == null ? reportedAt : lock.lockedAt();
        OffsetDateTime endedAt = time.isBefore(rental.getStartedAt()) ? rental.getStartedAt() : time;
        OffsetDateTime convertedAt = rental.getTheftConvertedAt();
        if (rental.getEndReason() == EndReason.THEFT_CONVERTED
                && convertedAt != null
                && !endedAt.isBefore(convertedAt)) {
            return new CorrectionEnd(Basis.THEFT_CONVERTED_AT, convertedAt, null);
        }
        return new CorrectionEnd(lock == null ? Basis.REPORTED_AT : Basis.LAST_LOCK, endedAt, null);
    }

    private static boolean isAfterOrUnknown(@Nullable OffsetDateTime time, OffsetDateTime reportedAt) {
        return time == null || time.isAfter(reportedAt);
    }

    private static @Nullable UnlockRecord last(List<UnlockRecord> unlocks) {
        return unlocks.stream().max(Comparator.comparing(UnlockRecord::order)).orElse(null);
    }
}
