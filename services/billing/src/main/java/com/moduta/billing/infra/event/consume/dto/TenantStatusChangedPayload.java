package com.moduta.billing.infra.event.consume.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-TNT-02 지자체 상태 변경. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantStatusChangedPayload {
    private @Nullable String tenantId;
    private @Nullable String changeType;
    private @Nullable String operationStatus;
    private @Nullable Flags flags;
    private @Nullable Long appliedNo;
    private @Nullable OffsetDateTime appliedAt;
    private @Nullable Long changeNo;
    private @Nullable Reservation reservation;

    /** 판정값 7개 가운데 쓰는 것 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Flags {
        @JsonProperty("isPurchaseAllowed")
        private @Nullable Boolean purchaseAllowed;
    }

    /** 남은 예정 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Reservation {
        private @Nullable Long reservationNo;
        private @Nullable String targetStatus;
        private @Nullable OffsetDateTime effectiveAt;
        private @Nullable Flags flags;
    }
}
