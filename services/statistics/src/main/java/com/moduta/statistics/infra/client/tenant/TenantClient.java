package com.moduta.statistics.infra.client.tenant;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import tools.jackson.databind.JsonNode;

/** F-STT-03·04 tenant 내부 HTTP 클라이언트(API-TNT-29·30·31). */
@HttpExchange("/internal/tenant")
public interface TenantClient {

    /** API-TNT-30 지자체 기본 정보 목록 조회. */
    @GetExchange("/tenants")
    JsonNode getTenantInfoList();

    /** API-TNT-29 지자체 최신 상태 확인. */
    @GetExchange("/tenants/{tenantId}/status")
    JsonNode getTenantStatus(@PathVariable String tenantId);

    /** API-TNT-31 실제 상태 변경 이력 제공. */
    @GetExchange("/tenants/{tenantId}/status-histories")
    JsonNode getStatusHistories(@PathVariable String tenantId, @RequestParam long afterAppliedNo);
}
