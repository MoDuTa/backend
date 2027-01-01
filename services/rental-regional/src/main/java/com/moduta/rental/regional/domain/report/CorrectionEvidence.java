package com.moduta.rental.regional.domain.report;

import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * 신고를 보정할 때 보는 단말 기록. 예상 종료 시각을 보여 줄 때(API-RNT-14)와 실제로 처리할 때(F-RNT-07)가 같은 규칙을 쓴다.
 *
 * @param lastLock 그 대여의 마지막 잠금 판정
 * @param unlocks 그 대여로 풀린 기록. 순서는 상관없다
 */
public record CorrectionEvidence(@Nullable LastLock lastLock, List<UnlockRecord> unlocks) {

    /** 임시잠금이 풀리지 않는다는 신고인지. 대여를 시작할 때 풀리지 않은 신고와 처리 방식이 다르다. */
    public static boolean isTemporaryLockReport(UserReport report) {
        return report.reportType() == ReportType.UNLOCK_FAIL && report.targetType() == TargetType.RENTAL;
    }

    /** 반납 보정의 종료 시각으로 쓸 마지막 잠금. 그 뒤에 풀었으면 쓰지 않는다. */
    public @Nullable LastLock findKeptLock() {
        @Nullable UnlockRecord lastUnlock = last(unlocks.stream());
        boolean isReleased =
                lastLock != null && lastUnlock != null && lastUnlock.order().compareTo(lastLock.order()) > 0;
        return isReleased ? null : lastLock;
    }

    /** 종료 후 점검의 종료 시각으로 쓸 잠금. 신고한 뒤에 다시 잠갔을 때만 있다. */
    public @Nullable LastLock findRelock(OffsetDateTime reportedAt) {
        @Nullable LastLock kept = findKeptLock();
        return kept != null && kept.lockedAt().isAfter(reportedAt) ? kept : null;
    }

    /** 마지막으로 풀린 시각의 늦은 쪽. 현장 확인 시각은 이 시각보다 뒤여야 한다. 풀린 기록이 없거나 시각을 모르면 null이다. */
    public @Nullable OffsetDateTime lastUnlockedAt() {
        @Nullable UnlockRecord lastUnlock = last(unlocks.stream());
        return lastUnlock == null ? null : lastUnlock.latestKnownAt();
    }

    /** 마지막으로 임시잠금을 푼 것이 신고 뒤이거나 언제인지 알 수 없는지. 지금 대여 중이면 종료 후 점검을 거절한다(F-RNT-07 E5). */
    public boolean isReopenedAfter(OffsetDateTime reportedAt) {
        @Nullable UnlockRecord lastUnlock = last(unlocks.stream().filter(UnlockRecord::isTemporary));
        return lastUnlock != null && isAfterOrUnknown(lastUnlock.occurredTo(), reportedAt);
    }

    /** 지금 대여 중인 대여의 반납 보정에 현장 확인 시각이 필요한지. 잠금 해제 실패 신고는 풀린 시각과 상관없이 필요하다(F-RNT-07 E5). */
    public boolean needsSiteCheck(UserReport report) {
        return report.reportType() == ReportType.UNLOCK_FAIL
                || (last(unlocks.stream()) != null && isAfterOrUnknown(lastUnlockedAt(), report.reportedAt()));
    }

    /** 신고한 뒤에 임시잠금을 풀고 실제로 탔는지. 그러면 요금 없이 끝낼 수 없다(F-RNT-07 E2). 언제 풀었는지 모르면 탄 것으로 보지 않는다. */
    public boolean hasRiddenAfter(OffsetDateTime reportedAt) {
        return unlocks.stream()
                .filter(UnlockRecord::isTemporary)
                .map(UnlockRecord::earliestKnownAt)
                .anyMatch(unlockedAt -> unlockedAt != null && unlockedAt.isAfter(reportedAt));
    }

    private static boolean isAfterOrUnknown(@Nullable OffsetDateTime time, OffsetDateTime reportedAt) {
        return time == null || time.isAfter(reportedAt);
    }

    private static @Nullable UnlockRecord last(Stream<UnlockRecord> unlocks) {
        return unlocks.max(Comparator.comparing(UnlockRecord::order)).orElse(null);
    }
}
