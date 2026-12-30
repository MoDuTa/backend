package com.moduta.rental.central.infra.client.rental;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.rental.central.infra.client.rental.dto.RecoveryResendClientRequest;
import com.moduta.rental.central.infra.client.rental.dto.RecoveryResendClientResponse;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.PostExchange;

/** 지역 rental의 내부 API */
public interface RegionalRentalClient {

    /** API-RNT-46 복구용 이벤트 재전송 요청 */
    @PostExchange("/internal/rental/recovery-resends")
    ApiResponse<RecoveryResendClientResponse> requestResend(
            @RequestHeader(ModutaHeaders.TENANT_ID) String tenantId, @RequestBody RecoveryResendClientRequest request);
}
