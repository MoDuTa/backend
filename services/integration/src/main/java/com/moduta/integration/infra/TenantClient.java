package com.moduta.integration.infra;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-ITG-05 지자체 상태 원본 조회 */
public interface TenantClient {
    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    JsonNode status(@PathVariable String tenantId);
}
