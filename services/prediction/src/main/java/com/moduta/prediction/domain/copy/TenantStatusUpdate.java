package com.moduta.prediction.domain.copy;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusChange;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** tenant가 알려 준 지자체 상태(EV-TNT-02, API-TNT-29). tenant의 판정값에는 예측용이 없어, 예측 갱신을 하는 상태인지를 판정값으로 계산해 둔다. */
public final class TenantStatusUpdate {

    private TenantStatusUpdate() {}

    /**
     * EV-TNT-02
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static TenantStatusChange<Boolean> fromEvent(
            @Nullable String changeType,
            @Nullable Long changeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation) {
        if (changeType == null) {
            throw new IllegalArgumentException("지자체 상태의 변경 종류가 없습니다: " + changeNo);
        }
        TenantStatusChange<Boolean> change =
                change(TenantStatusChange.Type.valueOf(changeType), changeNo, applied, reservation);
        if (!hasFieldsOfType(change)) {
            throw new IllegalArgumentException("지자체 상태의 변경 종류와 값이 맞지 않습니다: " + changeType + " " + changeNo);
        }
        return change;
    }

    /**
     * API-TNT-29. 최신 상태도 적용 확정과 같은 기준으로 반영한다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static TenantStatusChange<Boolean> fromSource(
            @Nullable Long latestChangeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation) {
        return change(TenantStatusChange.Type.APPLY, latestChangeNo, applied, reservation);
    }

    public static AppliedTenantStatus<Boolean> applied(
            @Nullable Long appliedNo, @Nullable String operationStatus, @Nullable OffsetDateTime appliedAt) {
        if (appliedNo == null || appliedNo < 1 || operationStatus == null || appliedAt == null) {
            throw new IllegalArgumentException("지자체의 현재 상태가 계약과 다릅니다: " + appliedNo);
        }
        TenantStatus status = TenantStatus.valueOf(operationStatus);
        return new AppliedTenantStatus<>(appliedNo, status, appliedAt.toInstant(), isRefreshTarget(status));
    }

    public static TenantReservation<Boolean> reservation(
            @Nullable Long reservationNo, @Nullable String targetStatus, @Nullable OffsetDateTime effectiveAt) {
        if (reservationNo == null || reservationNo < 1 || targetStatus == null || effectiveAt == null) {
            throw new IllegalArgumentException("지자체 상태의 예정이 계약과 다릅니다: " + reservationNo);
        }
        TenantStatus status = TenantStatus.valueOf(targetStatus);
        if (status != TenantStatus.PAUSED && status != TenantStatus.ENDED) {
            throw new IllegalArgumentException("예정 상태는 운영 중지나 운영 종료여야 합니다: " + targetStatus);
        }
        return new TenantReservation<>(reservationNo, status, effectiveAt.toInstant(), isRefreshTarget(status));
    }

    /** R-PRD-01 활성과 운영 중지인 지자체만 예측을 갱신한다. */
    static boolean isRefreshTarget(TenantStatus status) {
        return status == TenantStatus.ACTIVE || status == TenantStatus.PAUSED;
    }

    /** 예정을 바꾼 변경에 새 예정이 빠졌는데 반영하면 있던 예정이 지워지고, 같은 번호로는 되살릴 수 없다. */
    private static boolean hasFieldsOfType(TenantStatusChange<Boolean> change) {
        @Nullable TenantReservation<Boolean> reservation = change.reservation();
        return switch (change.type()) {
            case SCHEDULE, REPLACE -> reservation != null && reservation.reservationNo() == change.changeNo();
            case CANCEL -> reservation == null;
            case APPLY -> change.applied().appliedNo() == change.changeNo();
        };
    }

    private static TenantStatusChange<Boolean> change(
            TenantStatusChange.Type type,
            @Nullable Long changeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation) {
        if (changeNo == null
                || changeNo < applied.appliedNo()
                || (reservation != null && reservation.reservationNo() > changeNo)) {
            throw new IllegalArgumentException("지자체 상태의 변경 번호가 계약과 다릅니다: " + changeNo);
        }
        return new TenantStatusChange<>(type, changeNo, applied, reservation);
    }
}
