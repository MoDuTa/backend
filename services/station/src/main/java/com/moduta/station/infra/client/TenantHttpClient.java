package com.moduta.station.infra.client;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-STN-12 API-TNT-29·30 지역 원본 조회. 공통 내부 호출기가 인증과 지자체 헤더를 붙인다. */
public interface TenantHttpClient {
    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    JsonNode status(@PathVariable String tenantId, @RequestParam(required = false) @Nullable Long reservationNo);

    @GetExchange("/internal/tenant/tenants")
    JsonNode information(@RequestParam String tenantId);
}
