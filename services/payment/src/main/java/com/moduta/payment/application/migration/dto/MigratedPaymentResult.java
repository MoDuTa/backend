package com.moduta.payment.application.migration.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-10 기존 서비스 결제 저장. 저장한 값 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MigratedPaymentResult {
    private final String paymentId;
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
