package com.moduta.tenant.application.tenant.dto;

import java.time.Instant;
import java.util.List;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class SelectableListResult {
    private final int totalCount;
    private final List<SelectableTenantResult> tenants;
    private final Instant checkedAt;
}
