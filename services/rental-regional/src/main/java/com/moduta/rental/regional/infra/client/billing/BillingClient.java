package com.moduta.rental.regional.infra.client.billing;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.rental.regional.infra.client.billing.dto.EligibilityClientResponse;
import com.moduta.rental.regional.infra.client.billing.dto.PassUsageClientRequest;
import com.moduta.rental.regional.infra.client.billing.dto.PassUsageClientResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;

/** billing의 내부 API. */
public interface BillingClient {

    /** API-BIL-20 */
    @GetExchange("/internal/billing/rental-eligibility")
    ApiResponse<EligibilityClientResponse> getEligibility(@RequestParam String userId, @RequestParam String tenantId);

    /** API-BIL-21 */
    @PostExchange("/internal/billing/pass-usages")
    ApiResponse<PassUsageClientResponse> mark(
            @RequestHeader("Idempotency-Key") String idempotencyKey, @RequestBody PassUsageClientRequest request);

    /** API-BIL-22 */
    @GetExchange("/internal/billing/pass-usages/{rentRequestId}")
    ApiResponse<PassUsageClientResponse> getUsage(@PathVariable String rentRequestId);
}
