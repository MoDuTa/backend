package com.moduta.mileage.api.internal.dto;

import org.jspecify.annotations.Nullable;

/** API-MIL-13 이관 금액 정정 요청. */
public record AdjustMigrationRequest(
        @Nullable String requestId,
        @Nullable String tenantId,
        @Nullable String legacyOrgId,
        @Nullable String userId,
        @Nullable Long versionNo,
        @Nullable String sourceVersion,
        @Nullable String finalAmount,
        @Nullable String walletUnit,
        @Nullable String reason) {}
