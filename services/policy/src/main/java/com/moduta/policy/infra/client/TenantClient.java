package com.moduta.policy.infra.client;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

/** F-POL-01 공개 문서와 F-POL-04 가입 제시 목록 */
public interface TenantClient {
    record Selection(int totalCount, List<Local> tenants, Instant checkedAt) {}

    record Local(String tenantId, String tenantName) {}

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record Status(String tenantId, String operationStatus) {}

    @GetExchange("/internal/tenant/selectable-tenants")
    ApiResponse<Selection> active();

    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    ApiResponse<Status> status(@PathVariable String tenantId);
}
