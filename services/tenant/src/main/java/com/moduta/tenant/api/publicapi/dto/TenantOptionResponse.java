package com.moduta.tenant.api.publicapi.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantOptionResponse {
    private final String tenantId;
    private final String tenantName;
    private final MapBoundsResponse mapBounds;

    @JsonProperty("isReturnOnly")
    private final boolean returnOnly;
}
