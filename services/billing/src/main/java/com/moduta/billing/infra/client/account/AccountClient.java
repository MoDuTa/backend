package com.moduta.billing.infra.client.account;

import com.moduta.billing.infra.client.account.dto.BillingOperatorClientResponse;
import com.moduta.common.core.response.PageResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/** account의 내부 API. */
public interface AccountClient {

    /** API-ACC-64 */
    @GetExchange("/internal/account/billing-operators")
    PageResponse<BillingOperatorClientResponse> listBillingOperators(
            @RequestParam(required = false) @Nullable String cursor);
}
