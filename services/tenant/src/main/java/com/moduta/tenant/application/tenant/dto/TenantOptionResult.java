package com.moduta.tenant.application.tenant.dto;

import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantOptionResult {
    private final String tenantId;
    private final String tenantName;
    private final MapBoundsResult mapBounds;
    private final boolean returnOnly;
}
