package com.moduta.prediction.infra.client.tenant.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-TNT-29 응답. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantStatusClientResponse {
    private @Nullable String tenantId;
    private @Nullable String operationStatus;
    private @Nullable Long appliedNo;
    private @Nullable OffsetDateTime appliedAt;
    private @Nullable Long latestChangeNo;
    private @Nullable Reservation reservation;

    /** 유효한 예정 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Reservation {
        private @Nullable Long reservationNo;
        private @Nullable String targetStatus;
        private @Nullable OffsetDateTime effectiveAt;
    }
}
