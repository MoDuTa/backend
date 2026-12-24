package com.moduta.billing.domain.copy;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusChange;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** tenant가 알려 준 한 지자체의 상태(EV-TNT-02, API-TNT-29). 판정값은 '이용권 구매 가능' 하나만 쓴다. */
public record TenantStatusUpdate(String tenantId, TenantStatusChange<Boolean> change) {

    /**
     * EV-TNT-02
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static TenantStatusUpdate fromEvent(
            String tenantId,
            @Nullable String changeType,
            @Nullable Long changeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation) {
        if (changeType == null) {
            throw new IllegalArgumentException("지자체 상태의 변경 종류가 없습니다: " + changeNo);
        }
        TenantStatusUpdate update =
                of(tenantId, TenantStatusChange.Type.valueOf(changeType), changeNo, applied, reservation);
        if (!hasFieldsOfType(update.change())) {
            throw new IllegalArgumentException("지자체 상태의 변경 종류와 값이 맞지 않습니다: " + changeType + " " + changeNo);
        }
        return update;
    }

    /**
     * API-TNT-29. 최신 상태도 적용 확정과 같은 기준으로 반영한다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static TenantStatusUpdate fromSource(
            String tenantId,
            @Nullable Long latestChangeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation) {
        return of(tenantId, TenantStatusChange.Type.APPLY, latestChangeNo, applied, reservation);
    }

    public static AppliedTenantStatus<Boolean> applied(
            @Nullable Long appliedNo,
            @Nullable String operationStatus,
            @Nullable OffsetDateTime appliedAt,
            @Nullable Boolean isPurchaseAllowed) {
        if (appliedNo == null
                || appliedNo < 1
                || operationStatus == null
                || appliedAt == null
                || isPurchaseAllowed == null) {
            throw new IllegalArgumentException("지자체의 현재 상태가 계약과 다릅니다: " + appliedNo);
        }
        return new AppliedTenantStatus<>(
                appliedNo, TenantStatus.valueOf(operationStatus), appliedAt.toInstant(), isPurchaseAllowed);
    }

    public static TenantReservation<Boolean> reservation(
            @Nullable Long reservationNo,
            @Nullable String targetStatus,
            @Nullable OffsetDateTime effectiveAt,
            @Nullable Boolean isPurchaseAllowed) {
        if (reservationNo == null
                || reservationNo < 1
                || targetStatus == null
                || effectiveAt == null
                || isPurchaseAllowed == null) {
            throw new IllegalArgumentException("지자체 상태의 예정이 계약과 다릅니다: " + reservationNo);
        }
        TenantStatus target = TenantStatus.valueOf(targetStatus);
        if (target != TenantStatus.PAUSED && target != TenantStatus.ENDED) {
            throw new IllegalArgumentException("예정 상태는 운영 중지나 운영 종료여야 합니다: " + targetStatus);
        }
        return new TenantReservation<>(reservationNo, target, effectiveAt.toInstant(), isPurchaseAllowed);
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

    private static TenantStatusUpdate of(
            String tenantId,
            TenantStatusChange.Type type,
            @Nullable Long changeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation) {
        if (changeNo == null
                || changeNo < applied.appliedNo()
                || (reservation != null && reservation.reservationNo() > changeNo)) {
            throw new IllegalArgumentException("지자체 상태의 변경 번호가 계약과 다릅니다: " + changeNo);
        }
        return new TenantStatusUpdate(tenantId, new TenantStatusChange<>(type, changeNo, applied, reservation));
    }
}
