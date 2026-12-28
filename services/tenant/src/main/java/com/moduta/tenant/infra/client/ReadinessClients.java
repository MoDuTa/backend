package com.moduta.tenant.infra.client;

import com.moduta.common.core.response.ApiResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-TNT-03 활성화·재개 요청, F-TNT-04 요청 처리, F-TNT-09 목록·상세의 S1 점검 */
public final class ReadinessClients {
    private ReadinessClients() {}

    public interface Drivers {
        @GetExchange("/internal/account/tenants/{tenantId}/active-driver-count")
        ApiResponse<JsonNode> count(@PathVariable("tenantId") String tenantId);
    }

    public interface Policy {
        @GetExchange("/internal/policy/readiness-checks")
        ApiResponse<JsonNode> current(@RequestParam("tenantId") String tenantId);
    }

    public interface Station {
        @GetExchange("/internal/station/readiness-checks")
        ApiResponse<JsonNode> counts(@RequestHeader("X-Tenant-ID") String tenantId);
    }

    public interface Integration {
        @GetExchange("/internal/integration/activation-checks/current")
        ApiResponse<JsonNode> current(@RequestHeader("X-Tenant-ID") String tenantId);
    }
}
