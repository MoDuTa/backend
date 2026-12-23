package com.moduta.rental.regional.infra.client.tenant.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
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
    private @Nullable Flags flags;
    private @Nullable Long appliedNo;
    private @Nullable OffsetDateTime appliedAt;
    private @Nullable Long latestChangeNo;
    private @Nullable Reservation reservation;
    private @Nullable OffsetDateTime cleanupCompletedAt;

    /** 판정값 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Flags {
        @JsonProperty("isRentalAllowed")
        private @Nullable Boolean rentalAllowed;
    }

    /** 유효한 예정 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Reservation {
        private @Nullable Long reservationNo;
        private @Nullable String targetStatus;
        private @Nullable OffsetDateTime effectiveAt;
        private @Nullable Flags flags;
    }
}
