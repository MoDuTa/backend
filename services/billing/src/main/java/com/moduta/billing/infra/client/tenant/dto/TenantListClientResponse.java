package com.moduta.billing.infra.client.tenant.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-TNT-30 응답 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantListClientResponse {
    private @Nullable Integer totalCount;
    private @Nullable List<Tenant> tenants;

    /** 지자체 하나 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Tenant {
        private @Nullable String tenantId;
        private @Nullable String tenantName;
        private @Nullable Long infoChangeNo;
    }
}
