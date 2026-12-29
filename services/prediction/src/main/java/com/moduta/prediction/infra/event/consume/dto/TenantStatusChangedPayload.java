package com.moduta.prediction.infra.event.consume.dto;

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
    private @Nullable Long changeNo;
    private @Nullable Long appliedNo;
    private @Nullable String operationStatus;
    private @Nullable OffsetDateTime appliedAt;
    private @Nullable Reservation reservation;

    /** 이 변경 뒤에 남은 예정 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Reservation {
        private @Nullable Long reservationNo;
        private @Nullable String targetStatus;
        private @Nullable OffsetDateTime effectiveAt;
    }
}
