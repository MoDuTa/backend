package com.moduta.mileage.infra.client.tenant;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import tools.jackson.databind.JsonNode;

/** F-MIL-05 tenant 내부 HTTP 클라이언트(API-TNT-29·31). */
@HttpExchange("/internal/tenant")
public interface TenantClient {

    /** API-TNT-29 지자체 최신 상태 확인. */
    @GetExchange("/tenants/{tenantId}/status")
    JsonNode getStatus(@PathVariable String tenantId);

    /** API-TNT-31 실제 상태 변경 이력 제공. */
    @GetExchange("/tenants/{tenantId}/status-histories")
    JsonNode getStatusHistories(
            @PathVariable String tenantId, @RequestParam(required = false) @Nullable Long afterAppliedNo);
}
