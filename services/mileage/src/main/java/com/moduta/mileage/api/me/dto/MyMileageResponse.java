package com.moduta.mileage.api.me.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-MIL-06 내 마일리지 조회 응답 data 본문. */
@Getter
@Builder
public class MyMileageResponse {

    private final Summary summary;
    private final List<Entry> entries;

    @Getter
    @Builder
    public static class Summary {
        private final String availableBalance;
        private final String totalBalance;
        private final String heldAmount;
        private final int rideLimit;
        private final int dailyLimit;
        private final int monthlyLimit;
        private final int todayEarned;
        private final int todayRemaining;
        private final int monthEarned;
        private final int monthRemaining;
    }

    @Getter
    @Builder
    public static class Entry {
        private final String entryId;
        private final String entryType;
        private final int amount;
        private final OffsetDateTime occurredAt;
        private final @Nullable String tenantId;
        private final @Nullable String stationId;
        private final @Nullable String earnSide;
        private final @Nullable String rentalId;
        private final @Nullable String paymentId;
        private final @Nullable String migrationId;
        private final @Nullable String adjustmentId;
    }
}
