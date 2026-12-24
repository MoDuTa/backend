package com.moduta.tenant.api.internal.dto;

import java.time.Instant;
import java.util.List;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class SelectableListResponse {
    private final int totalCount;
    private final List<SelectableTenantResponse> tenants;
    private final Instant checkedAt;
}
