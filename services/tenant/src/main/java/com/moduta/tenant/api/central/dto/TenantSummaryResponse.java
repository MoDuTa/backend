package com.moduta.tenant.api.central.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantSummaryResponse {
    private final String tenantId;
    private final String officialCode;
    private final String tenantName;
    private final Instant registeredAt;
    private final String operationStatus;
    private final String deploymentStatus;
    private final String masterIssuanceStatus;
    private final boolean hasPendingRequest;

    @JsonProperty("isCleanupCompleted")
    private final boolean cleanupCompleted;
}
