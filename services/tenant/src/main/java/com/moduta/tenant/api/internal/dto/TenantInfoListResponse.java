package com.moduta.tenant.api.internal.dto;

import java.time.Instant;
import java.util.List;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantInfoListResponse {
    private final int totalCount;
    private final List<TenantInfoResponse> tenants;
    private final Instant checkedAt;
}
