package com.moduta.tenant.domain.tenant;

import static com.moduta.tenant.domain.TenantError.TNT_SOURCE_UNAVAILABLE;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** F-TNT-14 지자체 최신 상태 확인. 현재 상태와 유효한 예약은 별개로 판정한다. */
public record TenantStatus(
        String tenantId,
        Applied applied,
        long latest,
        @Nullable Reservation reservation,
        @Nullable Outcome outcome,
        End end) {
    public record Applied(
            String status, long no, Instant at, @Nullable Instant first) {}

    public record End(
            @Nullable String type,
            @Nullable Instant endedAt,
            @Nullable Instant cleaned) {}

    public record Reservation(long no, String target, Instant at) {
        private boolean validFor(Applied applied) {
            // 준비 전환과 활성화·재개 수락은 적용 번호를 갱신하고 기존 종료 예정은 유지한다.
            if ("ENDED".equals(applied.status()) || no == applied.no()) return false;
            if (no < applied.no()) {
                return "ENDED".equals(target)
                        && ("READY".equals(applied.status()) || "ACTIVE".equals(applied.status()));
            }
            return "ENDED".equals(target) || ("PAUSED".equals(target) && "ACTIVE".equals(applied.status()));
        }

        public boolean endsBy(Instant checkedAt) {
            return target.equals("ENDED") && !checkedAt.isBefore(at);
        }
    }

    public record Outcome(long no, String status, @Nullable Long closed) {}

    public TenantStatus {
        if (applied.no() > latest
                || (("ACTIVE".equals(applied.status()) || "PAUSED".equals(applied.status()))
                        && applied.first() == null)) throw TNT_SOURCE_UNAVAILABLE.failure();
        if (reservation != null && (reservation.no() > latest || !reservation.validFor(applied)))
            throw TNT_SOURCE_UNAVAILABLE.failure();
        if (outcome != null
                && (outcome.no() > latest
                        || (outcome.closed() != null && outcome.closed() > latest)
                        || ("RESERVED".equals(outcome.status())
                                && (reservation == null || reservation.no() != outcome.no()))))
            throw TNT_SOURCE_UNAVAILABLE.failure();
    }
}
