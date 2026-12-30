package com.moduta.rental.regional.infra.client.central;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.rental.regional.infra.client.central.dto.OccupationClientResponse;
import com.moduta.rental.regional.infra.client.central.dto.RecoveryClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.RecoveryClientResponse;
import com.moduta.rental.regional.infra.client.central.dto.ReoccupationClientRequest;
import com.moduta.rental.regional.infra.client.central.dto.SlotClientResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;

/** 중앙 rental의 내부 API. 첫 승인의 자리 잡기는 제한 시간이 달라 {@link CentralOccupationClient}에 있다. */
public interface CentralRentalClient {

    /** API-RNT-47 */
    @GetExchange("/internal/rental-history/slots/{userId}")
    ApiResponse<SlotClientResponse> getSlot(@PathVariable String userId);

    /** API-RNT-49 */
    @PostExchange("/internal/rental-history/slots/{userId}/reoccupations")
    ApiResponse<OccupationClientResponse> reoccupy(
            @PathVariable String userId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody ReoccupationClientRequest request);

    /** API-RNT-50 */
    @PostExchange("/internal/rental-history/recovery-requests")
    ApiResponse<RecoveryClientResponse> requestRecovery(@RequestBody RecoveryClientRequest request);
}
