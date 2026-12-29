package com.moduta.statistics.application.aggregate.dto;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STT-03 3단계 EV-TNT-02 지자체 상태 변경 반영 명령. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReflectTenantStatusChangedCommand {

    private final String tenantId;
    private final String changeType;
    private final long changeNo;
    private final long appliedNo;
    private final @Nullable Long previousAppliedNo;
    private final TenantStatus operationStatus;
    private final Instant appliedAt;
    private final @Nullable Long reservationNo;
    private final @Nullable TenantStatus scheduledStatus;
    private final @Nullable Instant scheduledAt;

    public boolean isApply() {
        return "APPLY".equals(changeType);
    }
}
