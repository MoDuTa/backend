package com.moduta.payment.infra.client.simulator;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.payment.infra.client.simulator.dto.ApprovePaymentClientRequest;
import com.moduta.payment.infra.client.simulator.dto.ApprovePaymentClientResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 결제 시뮬레이터(simulator)의 내부 API. */
public interface SimulatorClient {

    /** API-SIM-16 */
    @PostExchange("/internal/simulator/pg/approvals")
    @Nullable
    ApiResponse<@Nullable ApprovePaymentClientResponse> approvePayment(
            @RequestBody ApprovePaymentClientRequest request);
}
