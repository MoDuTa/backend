package com.moduta.station.domain.copy;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-STN-12 지자체 상태·정보 변경 반영. 적용과 예정은 순서가 서로 다른 두 기록이다. */
public record TenantSnapshot(
        @Nullable Current current,
        long latestChangeNo,
        @Nullable Reservation reservation) {

    public record Current(
            String status,
            JsonNode flags,
            long appliedNo,
            Instant appliedAt,
            @Nullable Instant endedAt) {
        public boolean permitsAssetRegistration() {
            return "READY".equals(status) || "ACTIVE".equals(status) || "PAUSED".equals(status);
        }
    }

    public record Reservation(long reservationNo, String status, JsonNode flags, Instant scheduledAt) {}

    public record Change(
            Current current,
            long changeNo,
            @Nullable Reservation reservation,
            Kind kind,
            @Nullable Long previousAppliedNo,
            @Nullable Long closedReservationNo) {}

    public enum Kind {
        SCHEDULE,
        REPLACE,
        CANCEL,
        APPLY,
        SOURCE
    }

    public record Decision(TenantSnapshot snapshot, boolean hasChanged, boolean needsReconciliation) {}

    public Decision apply(Change change) {
        if (current != null && current.endedAt() != null) {
            // 확정된 종료는 새 지자체 번호를 발급할 때까지 풀 수 없다.
            return new Decision(this, false, false);
        }
        boolean isSource = change.kind() == Kind.SOURCE;
        boolean isApply = change.kind() == Kind.APPLY;
        long applied = current == null ? 0 : current.appliedNo();
        boolean replaceCurrent = (isSource || isApply) && change.current().appliedNo() > applied;
        boolean replaceReservation = change.changeNo() > latestChangeNo;
        boolean conflict = (change.changeNo() == latestChangeNo && !Objects.equals(change.reservation(), reservation))
                || (change.current().appliedNo() == applied && !change.current().equals(current));
        if (!replaceCurrent && !replaceReservation) {
            return new Decision(this, false, !isSource && conflict);
        }

        Current next = replaceCurrent ? change.current() : current;
        if (next == null) {
            // 첫 통지가 예정이면 원본으로 현재 상태를 복구해야만 예정을 기록할 수 있다.
            return new Decision(this, false, true);
        }

        boolean missed = isApply
                ? !Objects.equals(change.previousAppliedNo(), applied)
                : change.current().appliedNo() != applied;
        Reservation remaining = replaceReservation ? change.reservation() : reservation;
        TenantSnapshot updated = new TenantSnapshot(
                next, Math.max(latestChangeNo, change.changeNo()), next.endedAt() == null ? remaining : null);
        return new Decision(updated, true, !isSource && (missed || conflict));
    }
}
