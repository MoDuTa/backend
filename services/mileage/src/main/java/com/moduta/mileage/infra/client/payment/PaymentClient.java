package com.moduta.mileage.infra.client.payment;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;

/** payment 서비스 내부 조회 API(API-PAY-09·13·14) HTTP 인터페이스. */
public interface PaymentClient {

    @PostExchange("/internal/payment/payment-status-queries")
    @Nullable
    JsonNode queryPaymentStatuses(@RequestBody PaymentStatusQueryBody body);

    @GetExchange("/internal/payment/daily-refund-summaries")
    @Nullable
    JsonNode getDailyRefundSummary(@RequestParam("tenantId") String tenantId, @RequestParam("date") String date);

    @GetExchange("/internal/payment/daily-refunds")
    @Nullable
    JsonNode getDailyRefunds(
            @RequestParam("tenantId") String tenantId,
            @RequestParam("date") String date,
            @RequestParam(value = "cursor", required = false) @Nullable String cursor,
            @RequestParam("size") int size);

    record PaymentStatusQueryBody(List<String> paymentIds) {}
}
