package com.moduta.rental.regional.infra.client.central.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-47 응답 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SlotClientResponse {
    private @Nullable String userId;
    private @Nullable String slotStatus;
    private @Nullable Occupant occupant;
    private @Nullable PendingFee pendingFee;

    /** 자리를 차지한 대여 요청이나 대여 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Occupant {
        private @Nullable String tenantId;
        private @Nullable String rentRequestId;
    }

    /** 요금 반영을 기다리는 대여 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class PendingFee {
        private @Nullable String tenantId;
        private @Nullable String rentalId;
    }
}
