package com.moduta.account.infra.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.common.core.response.ApiResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

/** F-ACC-11·13·14·16 지자체 계정 관리 직전의 API-TNT-29 지자체 최신 상태 확인. */
public interface TenantStatusClient {
    record Flags(
            @JsonProperty("isAccountManageAllowed") @Nullable
            Boolean isAccountManageAllowed) {}

    record Status(
            String tenantId,
            String operationStatus,
            @Nullable Flags flags) {}

    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    ApiResponse<Status> status(@PathVariable("tenantId") String tenantId);

    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    ApiResponse<tools.jackson.databind.JsonNode> latest(@PathVariable("tenantId") String tenantId);
}
