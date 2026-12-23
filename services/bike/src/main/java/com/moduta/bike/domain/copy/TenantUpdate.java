package com.moduta.bike.domain.copy;

import com.moduta.common.tenant.TenantStatusChange;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** F-BIK-10 지자체 변경 한 건. 실제 종료 시각과 원본 판정은 예약 상태와 구분한다. */
public record TenantUpdate(
        TenantStatusChange<Boolean> change,
        @Nullable Long previousAppliedNo,
        @Nullable Long closedReservationNo,
        @Nullable Instant endedAt,
        boolean fromSource) {}
