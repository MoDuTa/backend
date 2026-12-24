package com.moduta.rental.regional.domain.copy;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusChange;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * tenant가 알려 준 지자체 상태(EV-TNT-02, API-TNT-29). 판정값은 '대여 시작 가능' 하나만 쓴다.
 *
 * @param cleanupCompletedAt 정리 완료 시각. 이벤트에는 없다
 * @param isEvent 이벤트로 받았는지. 이벤트에는 사본이 바뀌지 않아도 저장했다고 답한다
 */
public record TenantStatusUpdate(
        TenantStatusChange<Boolean> change, @Nullable OffsetDateTime cleanupCompletedAt, boolean isEvent) {

    /**
     * EV-TNT-02
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static TenantStatusUpdate fromEvent(
            @Nullable String changeType,
            @Nullable Long changeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation) {
        if (changeType == null) {
            throw new IllegalArgumentException("지자체 상태의 변경 종류가 없습니다: " + changeNo);
        }
        return new TenantStatusUpdate(
                change(TenantStatusChange.Type.valueOf(changeType), changeNo, applied, reservation), null, true);
    }

    /**
     * API-TNT-29. 최신 상태도 적용 확정과 같은 기준으로 반영한다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static TenantStatusUpdate fromSource(
            @Nullable Long latestChangeNo,
            AppliedTenantStatus<Boolean> applied,
            @Nullable TenantReservation<Boolean> reservation,
            @Nullable OffsetDateTime cleanupCompletedAt) {
        return new TenantStatusUpdate(
                change(TenantStatusChange.Type.APPLY, latestChangeNo, applied, reservation), cleanupCompletedAt, false);
    }

    public static AppliedTenantStatus<Boolean> applied(
            @Nullable Long appliedNo,
            @Nullable String operationStatus,
            @Nullable OffsetDateTime appliedAt,
            @Nullable Boolean isRentalAllowed) {
        if (appliedNo == null
                || appliedNo < 1
                || operationStatus == null
                || appliedAt == null
                || isRentalAllowed == null) {
            throw new IllegalArgumentException("지자체의 현재 상태가 계약과 다릅니다: " + appliedNo);
        }
        return new AppliedTenantStatus<>(
                appliedNo, TenantStatus.valueOf(operationStatus), appliedAt.toInstant(), isRentalAllowed);
    }

    public static TenantReservation<Boolean> reservation(
            @Nullable Long reservationNo,
            @Nullable String targetStatus,
            @Nullable OffsetDateTime effectiveAt,
            @Nullable Boolean isRentalAllowed) {
        if (reservationNo == null
                || reservationNo < 1
                || targetStatus == null
                || effectiveAt == null
                || isRentalAllowed == null) {
            throw new IllegalArgumentException("지자체 상태의 예정이 계약과 다릅니다: " + reservationNo);
        }
        return new TenantReservation<>(
                reservationNo, TenantStatus.valueOf(targetStatus), effectiveAt.toInstant(), isRentalAllowed);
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
