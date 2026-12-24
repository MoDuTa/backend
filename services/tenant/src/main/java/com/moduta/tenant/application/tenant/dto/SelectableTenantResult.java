package com.moduta.tenant.application.tenant.dto;

import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class SelectableTenantResult {
    private final String tenantId;
    private final String tenantName;
}
