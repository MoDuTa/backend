package com.moduta.rental.central.infra.client.rental;

import com.moduta.rental.central.application.port.RegionalRentalPort;
import com.moduta.rental.central.domain.slot.BlockReason;
import com.moduta.rental.central.infra.client.rental.dto.RecoveryResendClientRequest;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RegionalRentalClientAdapter implements RegionalRentalPort {

    private final RegionalRentalClient client;

    @Override
    public ResendResult requestResend(String tenantId, String userId, BlockReason blockReason, String rentRequestId) {
        RecoveryResendClientRequest request = RecoveryResendClientRequest.builder()
                .userId(userId)
                .blockReason(blockReason.name())
                .rentRequestId(rentRequestId)
                .build();
        @Nullable String result = client.requestResend(tenantId, request).data().getResult();
        if (result == null) {
            throw new IllegalArgumentException("재전송 요청의 답에 결과가 없습니다: " + rentRequestId);
        }
        return ResendResult.valueOf(result);
    }
}
