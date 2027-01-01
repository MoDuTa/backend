package com.moduta.prediction.infra.client.integration;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.prediction.infra.client.integration.dto.StationNumbersClientResponse;
import org.springframework.web.service.annotation.GetExchange;

/** 같은 지역 integration의 내부 API. */
public interface IntegrationClient {

    /** API-ITG-11 */
    @GetExchange("/internal/integration/station-numbers")
    ApiResponse<StationNumbersClientResponse> getStationNumbers();
}
