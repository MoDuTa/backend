package com.moduta.rental.regional.infra.client.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.rental.regional.infra.client.central.dto.VerificationClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.VerificationClientResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 인수 검증 기록. 마지막 묶음에서 그 지자체의 이용 내역을 모두 대조하므로 30초(안)까지 기다린다(D-RNT-209). */
public interface CentralVerificationClient {

    /** API-RNT-53 */
    @PostExchange("/internal/rental-history/handovers/{prevTenantId}/verifications")
    ApiResponse<VerificationClientResponse> verify(
            @PathVariable String prevTenantId, @RequestBody VerificationClientRequest request);
}
