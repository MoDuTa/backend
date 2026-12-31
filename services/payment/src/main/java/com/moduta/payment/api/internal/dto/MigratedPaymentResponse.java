package com.moduta.payment.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-15·16의 저장한 값({@code saved}) */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MigratedPaymentResponse {
    private final String userId;
    private final String tenantId;
    private final String legacyOrgId;
    private final String sourceSystemId;
    private final String legacyPaymentId;
    private final @Nullable String sourcePassId;
    private final String productName;
    private final int amount;
    private final OffsetDateTime closedAt;
    private final String closedAtPrecision;
    private final String legacyMethod;
    private final String methodType;
    private final @Nullable OffsetDateTime refundCompletedAt;
    private final @Nullable String refundCompletedAtPrecision;
    private final @Nullable Integer refundAmount;
    private final OffsetDateTime savedAt;
}
