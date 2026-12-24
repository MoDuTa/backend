package com.moduta.tenant.application.tenant;

import com.moduta.tenant.application.tenant.dto.*;
import com.moduta.tenant.domain.tenant.TenantQueries;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-TNT-14 지자체 최신 상태 확인. 현재 적용과 예약을 같은 DB 스냅샷에서 읽는다. */
@Service
@RequiredArgsConstructor
public class GetTenantStatus {
    private final TenantQueries queries;
    private final Clock clock;

    public TenantStatusResult execute(String tenantId, @Nullable Long reservationNo) {
        var view = queries.status(tenantId, reservationNo);
        Instant checkedAt = clock.instant();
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
}
