package com.moduta.station.domain.copy;

import static com.moduta.station.domain.StationErrorCode.STN_TENANT_UNAVAILABLE;

import com.moduta.common.core.error.BusinessException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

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
        public Current {
            appliedAt = appliedAt.truncatedTo(ChronoUnit.MICROS);
            if (endedAt != null) endedAt = endedAt.truncatedTo(ChronoUnit.MICROS);
        }

        // 종료 예정 도달에 따라 달라지는 등록 허용값은 원본 조회 시각 기준으로 별도 검증한다.
        private boolean matches(Current other) {
            return appliedNo == other.appliedNo
                    && status.equals(other.status)
                    && appliedAt.equals(other.appliedAt)
                    && Objects.equals(endedAt, other.endedAt)
                    && (flags.equals(other.flags) || stableFlags().equals(other.stableFlags()));
        }

        private ObjectNode stableFlags() {
            ObjectNode values = (ObjectNode) flags.deepCopy();
            values.remove("isAssetRegistrationAllowed");
            return values;
        }

        public boolean permitsAssetRegistration() {
            return "READY".equals(status) || "ACTIVE".equals(status) || "PAUSED".equals(status);
        }
    }

    public record Reservation(long reservationNo, String status, JsonNode flags, Instant scheduledAt) {
        // 원본 시각으로 등록 가능 여부를 판정한 뒤 사본 저장과 비교에는 PostgreSQL의 정밀도를 쓴다.
        private Reservation atStoragePrecision() {
            return new Reservation(reservationNo, status, flags, scheduledAt.truncatedTo(ChronoUnit.MICROS));
        }
    }

    public record Change(
            Current current,
            long changeNo,
            @Nullable Reservation reservation,
            Kind kind,
            @Nullable Long previousAppliedNo,
            @Nullable Long closedReservationNo) {
        private @Nullable Reservation storedReservation() {
            return reservation == null ? null : reservation.atStoragePrecision();
        }
    }

    public enum Kind {
        SCHEDULE,
        REPLACE,
        CANCEL,
        APPLY,
        SOURCE
    }

    public record Decision(TenantSnapshot snapshot, boolean hasChanged, boolean needsReconciliation) {}

    /** 현재 상태와 예정은 독립적으로 갱신된다. 시각에 따라 바뀌는 등록 허용값은 원본에서 따로 확인한다. */
    public boolean matchesSource(Change source) {
        return current != null
                && current.matches(source.current())
                && latestChangeNo == source.changeNo()
                && Objects.equals(reservation, source.storedReservation());
    }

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
        Reservation incoming = change.storedReservation();
        boolean reservationConflict = change.changeNo() == latestChangeNo && !Objects.equals(incoming, reservation);
        // 예약 교체·취소는 새 번호를 받는다. 같은 번호의 모순된 원본으로 사본을 바꾸거나 등록하지 않는다.
        if (isSource && reservationConflict) throw new BusinessException(STN_TENANT_UNAVAILABLE);
        boolean conflict = reservationConflict
                || (current != null
                        && change.current().appliedNo() == applied
                        && !change.current().matches(current));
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
        Reservation remaining = replaceReservation ? incoming : reservation;
        TenantSnapshot updated = new TenantSnapshot(
                next, Math.max(latestChangeNo, change.changeNo()), next.endedAt() == null ? remaining : null);
        return new Decision(updated, true, !isSource && (missed || conflict));
    }
}
