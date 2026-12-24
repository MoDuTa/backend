package com.moduta.billing.infra.client.tenant;

import com.moduta.billing.infra.client.tenant.dto.TenantListClientResponse;
import com.moduta.billing.infra.client.tenant.dto.TenantStatusClientResponse;
import com.moduta.common.core.response.ApiResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

/** tenant의 내부 API. */
public interface TenantClient {

    /** API-TNT-30 */
    @GetExchange("/internal/tenant/tenants")
    ApiResponse<TenantListClientResponse> listTenants();

    /** API-TNT-29 */
    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    ApiResponse<TenantStatusClientResponse> getStatus(@PathVariable String tenantId);
}
