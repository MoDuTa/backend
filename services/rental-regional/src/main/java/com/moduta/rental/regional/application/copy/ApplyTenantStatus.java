package com.moduta.rental.regional.application.copy;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantStatusChange;
import com.moduta.common.tenant.TenantStatusCopy;
import com.moduta.rental.regional.application.port.NotificationEventPort;
import com.moduta.rental.regional.application.port.TenantStatusEventPort;
import com.moduta.rental.regional.domain.copy.TenantSnapshot;
import com.moduta.rental.regional.domain.copy.TenantSnapshotRepository;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import com.moduta.rental.regional.domain.rental.NoticeSentRepository;
import com.moduta.rental.regional.domain.rental.OpenRental;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-28 지자체 상태 변경 반영(1·2·4·5단계). 예정과 현재 상태를 따로 비교해 바꾸고, 저장했다고 tenant에 알린다. */
@Service
@RequiredArgsConstructor
public class ApplyTenantStatus {

    private static final String NOTICE_TYPE = "TENANT_STOPPED";
    private static final Duration NOTICE_VALID = Duration.ofDays(3);

    private final TenantSnapshotRepository snapshots;
    private final RentalRepository rentals;
    private final NoticeSentRepository notices;
    private final TenantStatusEventPort statusEvents;
    private final NotificationEventPort notifications;
    private final DatabaseTime databaseTime;

    /**
     * 더 새로운 예정과 현재 상태만 반영한다. 이벤트에는 바뀐 것이 없어도 저장했다고 답한다(E1).
     *
     * @return 사본의 현재 상태나 예정을 바꿨는지
     */
    @Transactional
    public boolean execute(TenantStatusUpdate update) {
        snapshots.lock();
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        TenantStatusCopy.Result<Boolean> result = apply(update.change());
        @Nullable AppliedTenantStatus<Boolean> current = result.copy().current();
        if (result.isChanged()) {
            snapshots.save(result.copy());
        }
        if (update.cleanupCompletedAt() != null) {
            snapshots.saveCleanupIfEnded(update.cleanupCompletedAt());
        }
        if (result.isApplied() && current != null) {
            notifyIfStopped(current, now);
        }
        if (update.isEvent() || result.isChanged()) {
            statusEvents.publishSaved(update.change().changeNo(), now);
        }
        return result.isChanged();
    }

    private TenantStatusCopy.Result<Boolean> apply(TenantStatusChange<Boolean> change) {
        Optional<TenantSnapshot> saved = snapshots.find();
        if (saved.isPresent()) {
            return saved.get().copy().apply(change);
        }
        // 어느 변경에나 지금의 현재 상태가 담겨 온다. 첫 행은 적용 확정이 아니어도 그 값으로 만든다(ERD 3.30)
        return TenantStatusCopy.<Boolean>empty()
                .apply(new TenantStatusChange<>(
                        TenantStatusChange.Type.APPLY, change.changeNo(), change.applied(), change.reservation()));
    }

    private void notifyIfStopped(AppliedTenantStatus<Boolean> current, OffsetDateTime now) {
        if (snapshots.markNotifiedIfStopped() == 0) {
            return;
        }
        OffsetDateTime validUntil = now.plus(NOTICE_VALID);
        for (OpenRental rental : rentals.findOpen()) {
            String causeId = "%s:%s:%d".formatted(rental.rentalId(), NOTICE_TYPE, current.appliedNo());
            if (notices.insertIfAbsent(causeId, NOTICE_TYPE, rental.rentalId(), validUntil) == 1) {
                notifications.requestTenantStopped(causeId, rental, current, validUntil);
            }
        }
    }
}
