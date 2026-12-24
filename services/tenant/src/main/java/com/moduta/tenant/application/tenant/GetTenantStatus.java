package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.TNT_SOURCE_UNAVAILABLE;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.tenant.dto.*;
import com.moduta.tenant.domain.tenant.TenantQueries;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** F-TNT-14 지자체 최신 상태 확인. 현재 적용과 예약을 같은 DB 스냅샷에서 읽는다. */
@Service
@RequiredArgsConstructor
public class GetTenantStatus {
    private final TenantQueries queries;
    private final DatabaseTime databaseTime;

    public TenantStatusResult execute(String tenantId, @Nullable Long reservationNo) {
        var view = queries.status(tenantId, reservationNo);
        Instant checkedAt;
        try {
            checkedAt = databaseTime.now();
        } catch (DataAccessException e) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
        var current = view.applied();
        String status = current.status();
        var first = current.first();
        var pending = view.reservation();
        var queried = view.outcome();
        var reservation = pending == null
                ? null
                : ReservationResult.builder()
                        .reservationNo(pending.no())
                        .targetStatus(pending.target())
                        .effectiveAt(pending.at())
                        .flags(flags(pending.target(), first != null, false))
                        .build();
        var outcome = queried == null
                ? null
                : ReservationOutcomeResult.builder()
                        .reservationNo(queried.no())
                        .status(queried.status())
                        .closedChangeNo(queried.closed())
                        .build();
        return TenantStatusResult.builder()
                .tenantId(view.tenantId())
                .operationStatus(status)
                .appliedNo(current.no())
                .latestChangeNo(view.latest())
                .appliedAt(current.at())
                .firstActivatedAt(first)
                .reservation(reservation)
                .reservationResult(outcome)
                .terminationType(view.end().type())
                .endedAt(view.end().endedAt())
                .cleanupCompletedAt(view.end().cleaned())
                .flags(flags(
                        status,
                        first != null && view.end().cleaned() == null,
                        pending != null && pending.endsBy(checkedAt)))
                .checkedAt(checkedAt)
                .build();
    }

    static TenantFlagsResult flags(String status, boolean recorded, boolean ending) {
        boolean active = status.equals("ACTIVE"), paused = status.equals("PAUSED");
        boolean manageable = active || paused || status.equals("READY");
        return TenantFlagsResult.builder()
                .selectable(active)
                .mapVisible(active || paused || (status.equals("ENDED") && recorded))
                .purchaseAllowed(active)
                .rentalAllowed(active)
                .policySaveAllowed(manageable)
                .accountManageAllowed(manageable)
                .assetRegistrationAllowed(manageable && !ending)
                .build();
    }

    static Map<String, Boolean> appliedFlags(String status, boolean recorded) {
        // 종료 예정 시각에 따른 등록 차단은 API-TNT-29의 내부 조회에만 적용한다.
        var v = flags(status, recorded, false);
        return Map.of(
                "isSelectable",
                v.isSelectable(),
                "isMapVisible",
                v.isMapVisible(),
                "isPurchaseAllowed",
                v.isPurchaseAllowed(),
                "isRentalAllowed",
                v.isRentalAllowed(),
                "isPolicySaveAllowed",
                v.isPolicySaveAllowed(),
                "isAccountManageAllowed",
                v.isAccountManageAllowed(),
                "isAssetRegistrationAllowed",
                v.isAssetRegistrationAllowed());
    }
}
