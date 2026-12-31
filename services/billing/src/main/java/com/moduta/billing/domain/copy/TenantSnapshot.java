package com.moduta.billing.domain.copy;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusCopy;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * 판정과 화면에 쓰는 지자체 사본 한 건.
 *
 * @param name 이름을 받은 적이 없으면 null
 */
public record TenantSnapshot(String tenantId, @Nullable String name, TenantStatusCopy<Boolean> status) {

    /** 이름만 먼저 왔으면 사본에 없는 지자체로 본다(F-BIL-22). */
    public boolean hasStatus() {
        return status.current() != null;
    }

    /**
     * 이용권을 사고 쓸 수 있는 지자체인지. 적용 시각이 지난 예정이 있으면 그 상태로 본다(D-BIL-22).
     *
     * <p>tenant가 주는 구매와 대여의 판정값은 모든 상태에서 같다(Tenant R-TNT-01). 청구는 구매 판정값 하나만 저장한다.
     */
    public boolean isPurchaseAllowed(Instant now) {
        @Nullable AppliedTenantStatus<Boolean> current = status.current();
        return status.dueReservation(now).map(TenantReservation::flags).orElse(current != null && current.flags());
    }

    /** 운영 종료가 적용 확정됐는지. 예정만 있거나 상태를 받은 적이 없으면 아니다. */
    public boolean isEnded() {
        @Nullable AppliedTenantStatus<Boolean> current = status.current();
        return current != null && current.status() == TenantStatus.ENDED;
    }

    /** 운영 중지·종료가 적용 확정된 현재 상태. 예정만 있거나 운영 중이면 null */
    public @Nullable AppliedTenantStatus<Boolean> findStopped() {
        @Nullable AppliedTenantStatus<Boolean> current = status.current();
        return current != null && (current.status() == TenantStatus.PAUSED || current.status() == TenantStatus.ENDED)
                ? current
                : null;
    }
}
