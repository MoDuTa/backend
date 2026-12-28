package com.moduta.report.infra.event.consume.dto;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** EV-TNT-02 지자체 상태 변경 페이로드. */
public record TenantStatusChangedPayload(
        @Nullable String tenantId,
        @Nullable String changeType,
        @Nullable Long changeNo,
        @Nullable Long appliedNo,
        @Nullable String operationStatus,
        @Nullable OffsetDateTime appliedAt,
        @Nullable ReservationPayload reservation) {

    public record ReservationPayload(
            @Nullable Long reservationNo,
            @Nullable String targetStatus,
            @Nullable OffsetDateTime effectiveAt) {}
}
