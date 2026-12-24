package com.moduta.tenant.api.internal.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class SelectableListResponse {
    private final int totalCount;
    private final List<SelectableTenantResponse> tenants;
    private final OffsetDateTime checkedAt;
}
