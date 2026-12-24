package com.moduta.billing.infra.client.policy;

import com.moduta.billing.infra.client.policy.dto.PolicyChangeOrderClientResponse;
import com.moduta.billing.infra.client.policy.dto.PolicySnapshotClientResponse;
import com.moduta.common.core.response.ApiResponse;
import java.util.List;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

/** policy의 내부 API. */
public interface PolicyClient {

    /** API-POL-18. 지자체를 주지 않으면 모든 지자체를 받는다. */
    @GetExchange("/internal/policy/change-orders")
    ApiResponse<List<PolicyChangeOrderClientResponse>> listChangeOrders();

    /** API-POL-19 */
    @GetExchange("/internal/policy/tenants/{tenantId}/policy-snapshot")
    ApiResponse<PolicySnapshotClientResponse> getSnapshot(@PathVariable String tenantId);
}
