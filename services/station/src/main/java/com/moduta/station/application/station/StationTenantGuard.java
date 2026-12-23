package com.moduta.station.application.station;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.copy.ApplyTenantSnapshot;
import com.moduta.station.application.port.TenantQuery;
import com.moduta.station.domain.copy.TenantSnapshot.Change;
import com.moduta.station.domain.copy.TenantSnapshot.Current;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import com.moduta.station.domain.copy.TenantSnapshotRepository.LockedStatus;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** F-STN-02·03 지자체 상태는 잠금 전에 원본에서 확인하고, 저장할 때 종료·상태 변경과 직렬화한다. */
@Component
@RequiredArgsConstructor
class StationTenantGuard {
    private final TenantQuery tenant;
    private final ApplyTenantSnapshot apply;
    private final TenantSnapshotRepository snapshots;
    private final Clock clock;

    Change registration() {
        Change approval = source();
        if (!approval.current().flags().path("isAssetRegistrationAllowed").asBoolean(false)) {
            throw new BusinessException(STN_REGISTRATION_BLOCKED);
        }
        return approval;
    }

    Change emergency() {
        Change approval = source();
        if (!"PAUSED".equals(approval.current().status())) throw new BusinessException(STN_EMERGENCY_NOT_ALLOWED);
        return approval;
    }

    void restoreMissingStatus() {
        try {
            if (!apply.hasReconciledStatus()) source();
        } catch (DataAccessException ex) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
    }

    private Change source() {
        try {
            return apply.execute(() -> tenant.status(null)).change();
        } catch (DataAccessException ex) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
    }

    private LockedStatus lock() {
        try {
            return snapshots.lockStatus();
        } catch (DataAccessException ex) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
    }

    void lockForRegistration(Change approval) {
        LockedStatus locked = lock();
        var snapshot = locked.snapshot();
        Current current = snapshot.current();
        if (current == null) throw new BusinessException(STN_TENANT_UNAVAILABLE);
        if (!current.permitsAssetRegistration()) throw new BusinessException(STN_REGISTRATION_BLOCKED);
        if (!snapshot.matchesSource(approval) || !apply.hasReconciledStatus(locked))
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        // 잠금을 기다리는 동안 번호가 바뀌지 않아도 종료 예정 시각이 지날 수 있다.
        var reservation = approval.reservation();
        if (reservation != null
                && "ENDED".equals(reservation.status())
                && !clock.instant().isBefore(reservation.scheduledAt())) {
            throw new BusinessException(STN_REGISTRATION_BLOCKED);
        }
    }

    void lockForChange(@Nullable Change emergency) {
        LockedStatus locked = lock();
        var snapshot = locked.snapshot();
        Current current = snapshot.current();
        if (current == null) throw new BusinessException(STN_TENANT_UNAVAILABLE);
        if ("ENDED".equals(current.status())) throw new BusinessException(STN_CHANGE_NOT_ALLOWED);
        // 재개 적용 통지보다 다음 예약이 먼저 오면 적용 번호만으로 이전 승인을 구별할 수 없다.
        if (emergency != null && !snapshot.matchesSource(emergency))
            throw new BusinessException(STN_EMERGENCY_NOT_ALLOWED);
        if (!apply.hasReconciledStatus(locked)) throw new BusinessException(STN_TENANT_UNAVAILABLE);
    }
}
