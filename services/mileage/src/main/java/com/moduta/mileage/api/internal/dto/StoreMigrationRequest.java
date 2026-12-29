package com.moduta.mileage.api.internal.dto;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** API-MIL-12 기존 서비스 마일리지 이관 저장 요청. */
public record StoreMigrationRequest(
        @Nullable String requestId,
        @Nullable String tenantId,
        @Nullable String legacyOrgId,
        @Nullable String sourceSystemId,
        @Nullable String closureRef,
        @Nullable OffsetDateTime closureConfirmedAt,
        @Nullable String sourceVersion,
        @Nullable Long versionNo,
        @Nullable String migrationRef,
        @Nullable String userId,
        @Nullable String accountRequestId,
        @Nullable String sourceRecordId,
        @Nullable String walletId,
        @Nullable String walletSeq,
        @Nullable String walletUnit,
        @Nullable String sourceAmount,
        @Nullable String originalExpiry) {}
