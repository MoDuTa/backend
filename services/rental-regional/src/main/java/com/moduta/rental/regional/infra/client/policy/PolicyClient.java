package com.moduta.rental.regional.infra.client.policy;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.rental.regional.infra.client.policy.dto.PolicyChangeOrderClientResponse;
import com.moduta.rental.regional.infra.client.policy.dto.PolicySnapshotClientResponse;
import java.util.List;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/** policy의 내부 API. */
public interface PolicyClient {

    /** API-POL-18 */
    @GetExchange("/internal/policy/change-orders")
    ApiResponse<List<PolicyChangeOrderClientResponse>> listChangeOrders(@RequestParam String tenantId);

    /** API-POL-19 */
    @GetExchange("/internal/policy/tenants/{tenantId}/policy-snapshot")
    ApiResponse<PolicySnapshotClientResponse> getSnapshot(@PathVariable String tenantId);
}
