package com.moduta.rental.regional.infra.client.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.rental.regional.infra.client.central.dto.PreserveRidesClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.PreserveRidesClientResponse;
import com.moduta.rental.regional.infra.client.central.dto.SwitchHandoverClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.SwitchHandoverClientResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 철거 전 상세 보존과 조회 전환. 오래 걸리는 인수 검증은 제한 시간이 달라 {@link CentralVerificationClient}에 있다. */
public interface CentralHandoverClient {

    /** API-RNT-52 */
    @PostExchange("/internal/rental-history/handovers/{prevTenantId}/rides")
    ApiResponse<PreserveRidesClientResponse> preserveRides(
            @PathVariable String prevTenantId, @RequestBody PreserveRidesClientRequest request);

    /** API-RNT-54 */
    @PostExchange("/internal/rental-history/handovers/{prevTenantId}/switches")
    ApiResponse<SwitchHandoverClientResponse> switchHandover(
            @PathVariable String prevTenantId, @RequestBody SwitchHandoverClientRequest request);
}
