package com.moduta.tenant.infra.client;

import com.moduta.common.core.response.ApiResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-TNT-12 정리 확인 · API-RNT-55 중앙 인수 검증 결과 조회 */
public interface RentalHandoverClient {
    @GetExchange("/internal/rental-history/handovers/{prevTenantId}")
    ApiResponse<JsonNode> current(@PathVariable("prevTenantId") String tenantId);
}
