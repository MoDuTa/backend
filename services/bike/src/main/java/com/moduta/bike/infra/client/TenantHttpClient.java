package com.moduta.bike.infra.client;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-BIK-01·10 API-TNT-29 상태 원본 HTTP 계약. */
public interface TenantHttpClient {
    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    JsonNode status(@PathVariable String tenantId);
}
