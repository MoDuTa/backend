package com.moduta.payment.api.internal;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.payment.api.internal.dto.DailyRefundResponse;
import com.moduta.payment.api.internal.dto.DailyRefundSummaryResponse;
import com.moduta.payment.api.internal.dto.MonthlyRecordResponse;
import com.moduta.payment.api.internal.dto.MonthlySummaryResponse;
import com.moduta.payment.api.internal.dto.MonthlyTenantsResponse;
import com.moduta.payment.api.internal.mapper.InternalReconciliationApiMapper;
import com.moduta.payment.application.reconciliation.GetDailyRefundSummary;
import com.moduta.payment.application.reconciliation.GetMonthlySummary;
import com.moduta.payment.application.reconciliation.ListDailyRefunds;
import com.moduta.payment.application.reconciliation.ListMonthlyRecords;
import com.moduta.payment.application.reconciliation.ListMonthlyTenants;
import com.moduta.payment.application.reconciliation.dto.DailyRefundResult;
import com.moduta.payment.application.reconciliation.dto.ListDailyRefundsCommand;
import com.moduta.payment.application.reconciliation.dto.ListMonthlyRecordsCommand;
import com.moduta.payment.application.reconciliation.dto.MonthlyRecordResult;
import com.moduta.payment.application.reconciliation.dto.RecordType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-PAY-09 월 대사·환불 대조 자료 제공. 월과 날짜가 빠진 요청은 빈 값으로 받아 기간 오류로 답한다. */
@RestController
@RequestMapping("/internal/payment")
@RequiredArgsConstructor
public class InternalReconciliationController {

    private static final String TENANT_ID = "[0-9]{3}";
    private static final int MAX_SIZE = 1000;
    private static final String DEFAULT_SIZE = "1000";

    private final ListMonthlyTenants listMonthlyTenants;
    private final GetMonthlySummary getMonthlySummary;
    private final ListMonthlyRecords listMonthlyRecords;
    private final GetDailyRefundSummary getDailyRefundSummary;
    private final ListDailyRefunds listDailyRefunds;
    private final InternalReconciliationApiMapper mapper;

    /** API-PAY-10 거래가 있는 지자체 목록 */
    @GetMapping("/monthly-tenants")
    @AllowedCallers(ServiceModule.SETTLEMENT)
    public ApiResponse<MonthlyTenantsResponse> listMonthlyTenants(@RequestParam(defaultValue = "") String month) {
        return ApiResponse.of(mapper.toResponse(listMonthlyTenants.execute(month)));
    }

    /** API-PAY-11 월 합계 */
    @GetMapping("/monthly-summaries")
    @AllowedCallers(ServiceModule.SETTLEMENT)
    public ApiResponse<MonthlySummaryResponse> getMonthlySummary(
            @RequestParam @Pattern(regexp = TENANT_ID) String tenantId, @RequestParam(defaultValue = "") String month) {
        return ApiResponse.of(mapper.toResponse(getMonthlySummary.execute(tenantId, month)));
    }

    /** API-PAY-12 월 항목 목록 */
    @GetMapping("/monthly-records")
    @AllowedCallers(ServiceModule.SETTLEMENT)
    public PageResponse<MonthlyRecordResponse> listMonthlyRecords(
            @RequestParam @Pattern(regexp = TENANT_ID) String tenantId,
            @RequestParam(defaultValue = "") String month,
            @RequestParam RecordType recordType,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size) {
        PageSlice<MonthlyRecordResult, String> page = listMonthlyRecords.execute(ListMonthlyRecordsCommand.builder()
                .tenantId(tenantId)
                .month(month)
                .recordType(recordType)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(page.map(mapper::toResponse).items(), page.nextKey(), page.size());
    }

    /** API-PAY-13 하루 환불 합계 */
    @GetMapping("/daily-refund-summaries")
    @AllowedCallers(ServiceModule.MILEAGE)
    public ApiResponse<DailyRefundSummaryResponse> getDailyRefundSummary(
            @RequestParam @Pattern(regexp = TENANT_ID) String tenantId, @RequestParam(defaultValue = "") String date) {
        return ApiResponse.of(mapper.toResponse(getDailyRefundSummary.execute(tenantId, date)));
    }

    /** API-PAY-14 하루 환불 목록 */
    @GetMapping("/daily-refunds")
    @AllowedCallers(ServiceModule.MILEAGE)
    public PageResponse<DailyRefundResponse> listDailyRefunds(
            @RequestParam @Pattern(regexp = TENANT_ID) String tenantId,
            @RequestParam(defaultValue = "") String date,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size) {
        PageSlice<DailyRefundResult, String> page = listDailyRefunds.execute(ListDailyRefundsCommand.builder()
                .tenantId(tenantId)
                .date(date)
                .cursor(cursor)
                .size(size)
                .build());
        return PageResponse.of(page.map(mapper::toResponse).items(), page.nextKey(), page.size());
    }
}
