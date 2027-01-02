package com.moduta.tenant.domain.tenant;

import java.time.*;
import org.jspecify.annotations.Nullable;

/** F-TNT-12 정리 확인. 마지막 정상 확인 시각과 이번 시도의 결과를 구분한다. */
public record RentalHandoverCheck(
        String tenantId,
        long endAppliedNo,
        long attemptNo,
        Status status,
        @Nullable Instant rentalCheckedAt,
        @Nullable Verification verification) {
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    public enum Status {
        ABSENT,
        CHECKING,
        CHECKED,
        NO_RECORD,
        MISMATCH,
        INVALID,
        FAILED
    }

    public record RoleResult(int checkedCount, boolean isSuccess) {}

    public record QueryResults(RoleResult citizen, RoleResult tenantAdmin, RoleResult centralAdmin) {}

    public record Verification(
            int verifyRound,
            boolean isPassed,
            Instant verifiedAt,
            int sourceCount,
            int receivedCount,
            int missingCount,
            int mismatchCount,
            QueryResults queryResults,
            boolean isSwitched,
            @Nullable Instant switchedAt,
            @Nullable Instant invalidatedAt,
            boolean hasLinkedRides,
            boolean hasViewableRides) {
        public boolean consistentAt(Instant checkedAt) {
            if (verifyRound < 1
                    || verifiedAt.isAfter(checkedAt)
                    || (!hasLinkedRides && hasViewableRides)
                    || isSwitched != (switchedAt != null)
                    || (invalidatedAt != null && isSwitched)
                    || (!isPassed && (isSwitched || invalidatedAt != null))) return false;
            Instant action = isSwitched ? switchedAt : invalidatedAt;
            if (action != null && (action.isBefore(verifiedAt) || action.isAfter(checkedAt))) return false;
            if (!isPassed) return true;
            var citizen = queryResults.citizen();
            var tenant = queryResults.tenantAdmin();
            var central = queryResults.centralAdmin();
            return sourceCount == receivedCount
                    && missingCount == 0
                    && mismatchCount == 0
                    && citizen.isSuccess()
                    && tenant.isSuccess()
                    && central.isSuccess()
                    && (sourceCount == 0) == (tenant.checkedCount() == 0)
                    && (sourceCount == 0) == (central.checkedCount() == 0)
                    && (sourceCount != 0 || citizen.checkedCount() == 0)
                    && (!isSwitched || !hasLinkedRides || citizen.checkedCount() > 0);
        }

        /** D-RNT-203. 검증 당시 연결이 있었는데 마지막 연결까지 사라졌으면 새 차수가 필요하다. */
        public boolean requiresNewRound() {
            return queryResults.citizen().checkedCount() > 0 && !hasLinkedRides;
        }

        public boolean follows(Verification previous) {
            if (verifyRound != previous.verifyRound) return verifyRound > previous.verifyRound;
            // 같은 차수의 검증 원본은 고정이다. 전환은 무효화할 때만 해제한다.
            return isPassed == previous.isPassed
                    && !(isSwitched && previous.requiresNewRound() && hasLinkedRides)
                    && verifiedAt.equals(previous.verifiedAt)
                    && sourceCount == previous.sourceCount
                    && receivedCount == previous.receivedCount
                    && missingCount == previous.missingCount
                    && mismatchCount == previous.mismatchCount
                    && queryResults.equals(previous.queryResults)
                    && (previous.invalidatedAt == null || previous.invalidatedAt.equals(invalidatedAt))
                    && (previous.switchedAt == null
                            || previous.switchedAt.equals(switchedAt)
                            || (invalidatedAt != null && !invalidatedAt.isBefore(previous.switchedAt)));
        }
    }

    public static boolean sameDay(Instant a, Instant b) {
        return a.atZone(KOREA).toLocalDate().equals(b.atZone(KOREA).toLocalDate());
    }

    public boolean freshAt(Instant now) {
        return status == Status.CHECKED
                && rentalCheckedAt != null
                && !rentalCheckedAt.isAfter(now)
                && sameDay(rentalCheckedAt, now)
                && Duration.between(rentalCheckedAt, now).compareTo(Duration.ofMinutes(10)) <= 0;
    }

    /** 차수 대조용이다. Gateway 증빙과 최종 승인 조건은 호출자가 별도로 대조한다. */
    public boolean usableAt(Instant now) {
        return freshAt(now)
                && verification != null
                && rentalCheckedAt != null
                && verification.consistentAt(rentalCheckedAt)
                && verification.isPassed()
                && verification.isSwitched()
                && !verification.requiresNewRound();
    }
}
