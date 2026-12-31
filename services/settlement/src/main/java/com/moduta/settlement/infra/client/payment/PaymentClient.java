package com.moduta.settlement.infra.client.payment;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.settlement.infra.client.payment.dto.MonthlyRecordClientResponse;
import com.moduta.settlement.infra.client.payment.dto.MonthlySummaryClientResponse;
import com.moduta.settlement.infra.client.payment.dto.MonthlyTenantsClientResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/** payment의 월 대사 자료(Payment API 명세서 3.4~3.6). */
public interface PaymentClient {

    /** API-PAY-10 거래가 있는 지자체 목록 */
    @GetExchange("/internal/payment/monthly-tenants")
    @Nullable
    ApiResponse<@Nullable MonthlyTenantsClientResponse> listMonthlyTenants(@RequestParam String month);

    /** API-PAY-11 월 합계 */
    @GetExchange("/internal/payment/monthly-summaries")
    @Nullable
    ApiResponse<@Nullable MonthlySummaryClientResponse> getMonthlySummary(
            @RequestParam String tenantId, @RequestParam String month);

    /** API-PAY-12 월 항목 목록 */
    @GetExchange("/internal/payment/monthly-records")
    @Nullable
    PageResponse<@Nullable MonthlyRecordClientResponse> listMonthlyRecords(
            @RequestParam String tenantId,
            @RequestParam String month,
            @RequestParam String recordType,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam int size);
}
