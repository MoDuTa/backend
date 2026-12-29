package com.moduta.payment.infra.client.simulator;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.payment.infra.client.simulator.dto.ApprovePaymentClientRequest;
import com.moduta.payment.infra.client.simulator.dto.ApprovePaymentClientResponse;
import com.moduta.payment.infra.client.simulator.dto.CancelPaymentClientRequest;
import com.moduta.payment.infra.client.simulator.dto.CardCancelClientResponse;
import com.moduta.payment.infra.client.simulator.dto.GetApprovalClientResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;

/** 결제 시뮬레이터(simulator)의 내부 API. */
public interface SimulatorClient {

    /** API-SIM-16 */
    @PostExchange("/internal/simulator/pg/approvals")
    @Nullable
    ApiResponse<@Nullable ApprovePaymentClientResponse> approvePayment(
            @RequestBody ApprovePaymentClientRequest request);

    /** API-SIM-17 */
    @PostExchange("/internal/simulator/pg/cancellations")
    @Nullable
    ApiResponse<@Nullable CardCancelClientResponse> cancelPayment(@RequestBody CancelPaymentClientRequest request);

    /** API-SIM-18 */
    @GetExchange("/internal/simulator/pg/approvals/{paymentId}")
    @Nullable
    ApiResponse<@Nullable GetApprovalClientResponse> getApproval(@PathVariable String paymentId);

    /** API-SIM-19 */
    @GetExchange("/internal/simulator/pg/cancellations/{refundId}")
    @Nullable
    ApiResponse<@Nullable CardCancelClientResponse> getCancel(@PathVariable String refundId);
}
