package com.moduta.report.infra.client.tenant;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-RPT-08 중앙 tenant 최신 상태 확인 내부 API 클라이언트(API-TNT-29). */
public interface TenantClient {

    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    JsonNode getStatus(@PathVariable("tenantId") String tenantId);
}
