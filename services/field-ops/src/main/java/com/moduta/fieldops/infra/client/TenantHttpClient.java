package com.moduta.fieldops.infra.client;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 지자체 최신 상태 확인(API-TNT-29). */
public interface TenantHttpClient {
    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    JsonNode status(@PathVariable String tenantId);
}
