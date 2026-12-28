package com.moduta.report.application.tenant.dto;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-08 EV-TNT-02 지자체 상태 변경 반영 입력. */
@Getter
@Builder
public class ApplyTenantStatusChangedCommand {

    private final ChangeType changeType;
    private final long changeNo;
    private final long appliedNo;
    private final TenantStatus operationStatus;
    private final Instant appliedAt;
    private final @Nullable Long reservationNo;
    private final @Nullable TenantStatus scheduledStatus;
    private final @Nullable Instant scheduledAt;

    public enum ChangeType {
        SCHEDULE,
        REPLACE,
        CANCEL,
        APPLY
    }
}
