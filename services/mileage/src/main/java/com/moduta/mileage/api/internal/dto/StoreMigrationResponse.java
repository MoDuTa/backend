package com.moduta.mileage.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-MIL-12 기존 서비스 마일리지 이관 저장 응답. */
@Getter
@Builder
public class StoreMigrationResponse {

    private final String requestId;
    private final String outcome;
    private final @Nullable String rejectReason;
    private final @Nullable String migrationId;
    private final @Nullable String firstRequestId;
    private final @Nullable String sourceRecordId;
    private final @Nullable String userId;
    private final @Nullable OffsetDateTime storedAt;
    private final @Nullable String sourceAmount;
    private final @Nullable String walletUnit;
    private final @Nullable String conversionRule;
    private final @Nullable Integer initialPoints;
    private final @Nullable String availableBefore;
    private final @Nullable String availableAfter;
    private final @Nullable String heldAtStore;
}
