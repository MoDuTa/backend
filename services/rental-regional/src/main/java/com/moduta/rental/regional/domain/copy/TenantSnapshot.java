package com.moduta.rental.regional.domain.copy;

import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatusCopy;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * 저장된 지자체 상태 사본.
 *
 * @param isScheduleAsked 적용 시각이 지난 지금의 예정을 tenant에 이미 물었는지
 */
public record TenantSnapshot(TenantStatusCopy<Boolean> copy, boolean isScheduleAsked) {

    /** 적용 시각에서 {@code delay}가 지나도록 확정이 오지 않았고 아직 묻지 않은 예정 */
    public Optional<TenantReservation<Boolean>> findDelayedReservation(OffsetDateTime now, Duration delay) {
        return isScheduleAsked
                ? Optional.empty()
                : copy.dueReservation(now.minus(delay).toInstant());
    }
}
