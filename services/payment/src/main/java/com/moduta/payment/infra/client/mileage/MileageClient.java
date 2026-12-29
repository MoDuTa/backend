package com.moduta.payment.infra.client.mileage;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.payment.infra.client.mileage.dto.HoldMileageClientRequest;
import com.moduta.payment.infra.client.mileage.dto.HoldMileageClientResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.PostExchange;

/** mileage의 내부 API. */
public interface MileageClient {

    /** API-MIL-11 */
    @PostExchange("/internal/mileage/reservations")
    @Nullable
    ApiResponse<@Nullable HoldMileageClientResponse> hold(
            @RequestHeader(ModutaHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
            @RequestBody HoldMileageClientRequest request);
}
