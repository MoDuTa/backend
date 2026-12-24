package com.moduta.billing.application.copy;

import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.billing.domain.notice.ClosureNoticeJobRepository;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusChange;
import com.moduta.common.tenant.TenantStatusCopy;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림(1단계, E1). 예정과 현재 상태를 따로 비교해 바꾸고, 운영 중지·종료가 적용됐으면 알림 작업을
 * 한 건 저장한다.
 */
@Service
@RequiredArgsConstructor
public class ApplyTenantStatus {

    private final TenantSnapshotRepository snapshots;
    private final ClosureNoticeJobRepository noticeJobs;

    @Transactional
    public void execute(TenantStatusUpdate update) {
        TenantStatusCopy<Boolean> saved = snapshots.lockStatus(update.tenantId());
        TenantStatusCopy.Result<Boolean> result = saved.apply(toChange(saved, update.change()));
        if (!result.isChanged()) {
            return;
        }
        snapshots.saveStatus(update.tenantId(), result.copy());
        @Nullable AppliedTenantStatus<Boolean> current = result.copy().current();
        if (result.isApplied() && current != null && isStopped(current.status())) {
            noticeJobs.insertIfAbsent(update.tenantId(), current.appliedNo(), current.status());
        }
    }

    /** 어느 변경에나 지금의 현재 상태가 담겨 온다. 처음 받은 변경은 적용 확정이 아니어도 그 값으로 사본을 만든다. */
    private static TenantStatusChange<Boolean> toChange(
            TenantStatusCopy<Boolean> saved, TenantStatusChange<Boolean> change) {
        return saved.current() != null
                ? change
                : new TenantStatusChange<>(
                        TenantStatusChange.Type.APPLY, change.changeNo(), change.applied(), change.reservation());
    }

    private static boolean isStopped(TenantStatus status) {
        return status == TenantStatus.PAUSED || status == TenantStatus.ENDED;
    }
}
