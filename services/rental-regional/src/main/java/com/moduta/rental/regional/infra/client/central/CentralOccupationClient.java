package com.moduta.rental.regional.infra.client.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.rental.regional.infra.client.central.dto.OccupationClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.OccupationClientResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.PostExchange;

/** 첫 승인의 자리 잡기. 허가값을 8초 안에 전달해야 해서 다른 API보다 짧게 기다린다(API 명세서 1.2). */
public interface CentralOccupationClient {

    /** API-RNT-48 */
    @PostExchange("/internal/rental-history/slots/{userId}/occupations")
    ApiResponse<OccupationClientResponse> occupy(
            @PathVariable String userId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody OccupationClientRequest request);
}
