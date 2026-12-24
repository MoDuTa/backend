package com.moduta.tenant.api.internal.dto;

import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class TenantInfoResponse {
    private final String tenantId;
    private final String tenantName;
    private final long infoChangeNo;
}
