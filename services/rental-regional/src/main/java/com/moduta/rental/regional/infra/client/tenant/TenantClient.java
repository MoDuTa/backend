package com.moduta.rental.regional.infra.client.tenant;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.rental.regional.infra.client.tenant.dto.TenantStatusClientResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/** tenant의 내부 API. */
public interface TenantClient {

    /** API-TNT-29 */
    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    ApiResponse<TenantStatusClientResponse> getStatus(
            @PathVariable String tenantId, @RequestParam(required = false) @Nullable Long reservationNo);
}
