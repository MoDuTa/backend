package com.moduta.payment.infra.client.simulator;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.payment.MockCard;
import com.moduta.payment.infra.client.simulator.dto.ApprovePaymentClientRequest;
import com.moduta.payment.infra.client.simulator.dto.ApprovePaymentClientResponse;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/** 카드 승인(API-SIM-16). 승인이나 거절이라고 분명히 답한 것만 결과로 보고, 나머지는 모두 결과를 모르는 것으로 둔다(API 명세서 3.9). */
@Component
@RequiredArgsConstructor
class SimulatorClientAdapter implements SimulatorPort {

    private static final Logger log = LoggerFactory.getLogger(SimulatorClientAdapter.class);
    private static final int SERVER_ERROR = 500;

    private final SimulatorClient client;

    @Override
    public CardApprovalResult requestApproval(String paymentId, int cardAmount, MockCard mockCard) {
        ApprovePaymentClientRequest request = ApprovePaymentClientRequest.builder()
                .paymentId(paymentId)
                .amount(cardAmount)
                .mockCard(mockCard.name())
                .build();
        @Nullable ApiResponse<@Nullable ApprovePaymentClientResponse> response;
        try {
            response = client.approvePayment(request);
        } catch (RemoteCallException e) {
            @Nullable Integer status = e.getStatus();
            if (status == null || status >= SERVER_ERROR) {
                log.warn("카드 승인의 결과를 받지 못해 승인 중으로 둡니다: {}", e.getMessage());
            } else {
                log.error("카드 승인이 정상이면 생기지 않는 오류로 거절됐습니다. 승인 중으로 둡니다: {}", e.getMessage());
            }
            return CardApprovalResult.UNKNOWN;
        } catch (RestClientException e) {
            log.error("카드 승인의 응답을 읽지 못했습니다. 승인 중으로 둡니다", e);
            return CardApprovalResult.UNKNOWN;
        }
        @Nullable ApprovePaymentClientResponse data = response == null ? null : response.data();
        @Nullable String result = data == null ? null : data.getResult();
        if ("APPROVED".equals(result)) {
            return CardApprovalResult.APPROVED;
        }
        if ("DECLINED".equals(result)) {
            return CardApprovalResult.DECLINED;
        }
        log.error("카드 승인의 응답이 계약과 다릅니다. 승인 중으로 둡니다. 결과 {}", result);
        return CardApprovalResult.UNKNOWN;
    }
}
