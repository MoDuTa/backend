package com.moduta.prediction.infra.client.tenant;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.prediction.infra.client.tenant.dto.TenantStatusClientResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

/** tenant의 내부 API. */
public interface TenantClient {

    /** API-TNT-29. 예약의 결과를 확인하지 않으므로 {@code reservationNo}는 보내지 않는다. */
    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    ApiResponse<TenantStatusClientResponse> getStatus(@PathVariable String tenantId);
}
