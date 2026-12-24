package com.moduta.tenant.application.tenant.dto;

import java.time.Instant;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantSummaryResult {
    private final String tenantId;
    private final String officialCode;
    private final String tenantName;
    private final Instant registeredAt;
    private final String operationStatus;
    private final String deploymentStatus;
    private final String masterIssuanceStatus;
    private final boolean hasPendingRequest;
    private final boolean cleanupCompleted;
}
