package com.moduta.payment.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.payment.api.internal.mapper.InternalReconciliationApiMapperImpl;
import com.moduta.payment.application.reconciliation.GetDailyRefundSummary;
import com.moduta.payment.application.reconciliation.GetMonthlySummary;
import com.moduta.payment.application.reconciliation.ListDailyRefunds;
import com.moduta.payment.application.reconciliation.ListMonthlyRecords;
import com.moduta.payment.application.reconciliation.ListMonthlyTenants;
import com.moduta.payment.application.reconciliation.dto.DailyRefundResult;
import com.moduta.payment.application.reconciliation.dto.DailyRefundSummaryResult;
import com.moduta.payment.application.reconciliation.dto.ListDailyRefundsCommand;
import com.moduta.payment.application.reconciliation.dto.ListMonthlyRecordsCommand;
import com.moduta.payment.application.reconciliation.dto.MonthlyRecordResult;
import com.moduta.payment.application.reconciliation.dto.MonthlySummaryResult;
import com.moduta.payment.application.reconciliation.dto.MonthlyTenantsResult;
import com.moduta.payment.application.reconciliation.dto.RecordType;
import com.moduta.payment.config.PaymentConfig;
import com.moduta.payment.domain.PaymentErrorCode;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(InternalReconciliationController.class)
@Import({PaymentConfig.class, InternalReconciliationApiMapperImpl.class})
class InternalReconciliationControllerTest {

    private static final String MONTHLY_TENANTS = "/internal/payment/monthly-tenants";
    private static final String MONTHLY_SUMMARIES = "/internal/payment/monthly-summaries";
    private static final String MONTHLY_RECORDS = "/internal/payment/monthly-records";
    private static final String DAILY_SUMMARIES = "/internal/payment/daily-refund-summaries";
    private static final String DAILY_REFUNDS = "/internal/payment/daily-refunds";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListMonthlyTenants listMonthlyTenants;

    @MockitoBean
    GetMonthlySummary getMonthlySummary;

    @MockitoBean
    ListMonthlyRecords listMonthlyRecords;

    @MockitoBean
    GetDailyRefundSummary getDailyRefundSummary;

    @MockitoBean
    ListDailyRefunds listDailyRefunds;

    @Test
    @DisplayName("API-PAY-10 월과 지자체 번호를 답한다")
    void listsTenants() throws Exception {
        when(listMonthlyTenants.execute("2026-12"))
                .thenReturn(MonthlyTenantsResult.builder()
                        .month("2026-12")
                        .tenantIds(List.of("001", "002"))
                        .build());

        answers(
                send(ServiceModule.SETTLEMENT, MONTHLY_TENANTS + "?month=2026-12"),
                "{\"data\":{\"month\":\"2026-12\",\"tenantIds\":[\"001\",\"002\"]}}");
    }

    @Test
    @DisplayName("API-PAY-11 건수는 정수로, 금액의 합계는 10진 문자열로 답한다")
    void getsMonthlySummary() throws Exception {
        when(getMonthlySummary.execute("001", "2026-12"))
                .thenReturn(MonthlySummaryResult.builder()
                        .tenantId("001")
                        .month("2026-12")
                        .paymentItemCount(1520)
                        .itemAmountTotal(4_560_000_000L)
                        .cardAmountTotal(4_100_000)
                        .mileageAmountTotal(460_000)
                        .refundCount(12)
                        .refundAmountTotal(24_000)
                        .cardCancelAmountTotal(21_000)
                        .build());

        answers(send(ServiceModule.SETTLEMENT, MONTHLY_SUMMARIES + "?tenantId=001&month=2026-12"), """
                {"data":{"tenantId":"001","month":"2026-12","paymentItemCount":1520,"itemAmountTotal":"4560000000",
                         "cardAmountTotal":"4100000","mileageAmountTotal":"460000","refundCount":12,
                         "refundAmountTotal":"24000","cardCancelAmountTotal":"21000","mileageRestoreAmountTotal":"0"}}
                """);
    }

    @Test
    @DisplayName("API-PAY-12 결제 항목에는 환불의 필드를, 환불에는 결제 항목의 필드를 넣지 않는다")
    void listsMonthlyRecords() throws Exception {
        MonthlyRecordResult item = record().amount(3000)
                .sourceType("PASS_PURCHASE")
                .sourceId("S1")
                .sourceItemId("S1")
                .cardAmount(3000)
                .mileageAmount(0)
                .closedAt(OffsetDateTime.parse("2026-12-01T01:01:12Z"))
                .build();
        when(listMonthlyRecords.execute(any())).thenReturn(new PageSlice<>(List.of(item), "다음", 1000));
        answers(
                send(ServiceModule.SETTLEMENT, MONTHLY_RECORDS + "?tenantId=001&month=2026-12&recordType=PAYMENT_ITEM"),
                """
                {"data":[{"paymentId":"P1","paymentItemId":"I1","userId":"U1","tenantId":"001","itemType":"PASS",
                          "sourceType":"PASS_PURCHASE","sourceId":"S1","sourceItemId":"S1","amount":3000,
                          "cardAmount":3000,"mileageAmount":0,"closedAt":"2026-12-01T10:01:12+09:00"}],
                 "page":{"nextCursor":"다음","size":1000}}
                """);

        MonthlyRecordResult refund = record().amount(1000)
                .refundId("R1")
                .refundReasonId("RR1")
                .cardCancelAmount(1000)
                .mileageRestoreAmount(0)
                .completedAt(OffsetDateTime.parse("2026-12-05T00:00:03Z"))
                .build();
        when(listMonthlyRecords.execute(any())).thenReturn(new PageSlice<>(List.of(refund), null, 10));
        answers(
                send(
                        ServiceModule.SETTLEMENT,
                        MONTHLY_RECORDS + "?tenantId=001&month=2026-12&recordType=REFUND&cursor=C1&size=10"),
                """
                {"data":[{"paymentId":"P1","paymentItemId":"I1","userId":"U1","tenantId":"001","itemType":"PASS",
                          "amount":1000,"refundId":"R1","refundReasonId":"RR1","cardCancelAmount":1000,
                          "mileageRestoreAmount":0,"completedAt":"2026-12-05T09:00:03+09:00"}],
                 "page":{"nextCursor":null,"size":10}}
                """);

        ArgumentCaptor<ListMonthlyRecordsCommand> commands = ArgumentCaptor.forClass(ListMonthlyRecordsCommand.class);
        verify(listMonthlyRecords, times(2)).execute(commands.capture());
        assertThat(commands.getAllValues())
                .usingRecursiveFieldByFieldElementComparator()
                .containsExactly(
                        ListMonthlyRecordsCommand.builder()
                                .tenantId("001")
                                .month("2026-12")
                                .recordType(RecordType.PAYMENT_ITEM)
                                .size(1000)
                                .build(),
                        ListMonthlyRecordsCommand.builder()
                                .tenantId("001")
                                .month("2026-12")
                                .recordType(RecordType.REFUND)
                                .cursor("C1")
                                .size(10)
                                .build());
    }

    @Test
    @DisplayName("API-PAY-13 건수는 정수로, 복구액의 합계는 10진 문자열로 답한다")
    void getsDailySummary() throws Exception {
        when(getDailyRefundSummary.execute("001", "2026-12-18"))
                .thenReturn(DailyRefundSummaryResult.builder()
                        .tenantId("001")
                        .date("2026-12-18")
                        .refundCount(3)
                        .mileageRestoreAmountTotal(900)
                        .build());

        answers(send(ServiceModule.MILEAGE, DAILY_SUMMARIES + "?tenantId=001&date=2026-12-18"), """
                {"data":{"tenantId":"001","date":"2026-12-18","refundCount":3,"mileageRestoreAmountTotal":"900"}}
                """);
    }

    @Test
    @DisplayName("API-PAY-14 명세의 필드로 답하고 건수를 정하지 않으면 1,000건까지 준다")
    void listsDailyRefunds() throws Exception {
        when(listDailyRefunds.execute(any()))
                .thenReturn(new PageSlice<>(
                        List.of(DailyRefundResult.builder()
                                .refundId("R1")
                                .refundReasonId("RR1")
                                .paymentId("P1")
                                .paymentItemId("I1")
                                .userId("U1")
                                .tenantId("001")
                                .itemType("PASS")
                                .amount(1000)
                                .cardCancelAmount(700)
                                .mileageRestoreAmount(300)
                                .completedAt(OffsetDateTime.parse("2026-12-18T00:00:03.123456Z"))
                                .build()),
                        null,
                        1000));

        answers(send(ServiceModule.MILEAGE, DAILY_REFUNDS + "?tenantId=001&date=2026-12-18&cursor=C1"), """
                {"data":[{"refundId":"R1","refundReasonId":"RR1","paymentId":"P1","paymentItemId":"I1","userId":"U1",
                          "tenantId":"001","itemType":"PASS","amount":1000,"cardCancelAmount":700,
                          "mileageRestoreAmount":300,"completedAt":"2026-12-18T09:00:03.123456+09:00"}],
                 "page":{"nextCursor":null,"size":1000}}
                """);

        ArgumentCaptor<ListDailyRefundsCommand> command = ArgumentCaptor.forClass(ListDailyRefundsCommand.class);
        verify(listDailyRefunds).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListDailyRefundsCommand.builder()
                        .tenantId("001")
                        .date("2026-12-18")
                        .cursor("C1")
                        .size(1000)
                        .build());
    }

    @ParameterizedTest
    @CsvSource({
        "SETTLEMENT, " + MONTHLY_TENANTS,
        "SETTLEMENT, " + MONTHLY_SUMMARIES + "?tenantId=001",
        "SETTLEMENT, " + MONTHLY_RECORDS + "?tenantId=001&recordType=REFUND",
        "MILEAGE, " + DAILY_SUMMARIES + "?tenantId=001",
        "MILEAGE, " + DAILY_REFUNDS + "?tenantId=001"
    })
    @DisplayName("API-PAY-10~14 월이나 날짜가 빠진 요청은 입력 오류가 아니라 기간 오류로 답한다")
    void answersMissingPeriod(ServiceModule caller, String uri) throws Exception {
        BusinessException rejection = new BusinessException(PaymentErrorCode.PAY_PERIOD_INVALID);
        when(listMonthlyTenants.execute("")).thenThrow(rejection);
        when(getMonthlySummary.execute("001", "")).thenThrow(rejection);
        when(listMonthlyRecords.execute(any())).thenThrow(rejection);
        when(getDailyRefundSummary.execute("001", "")).thenThrow(rejection);
        when(listDailyRefunds.execute(any())).thenThrow(rejection);

        rejected(send(caller, uri), 400, "PAY_PERIOD_INVALID");
    }

    @ParameterizedTest
    @CsvSource({
        "SETTLEMENT, " + MONTHLY_SUMMARIES + "?month=2026-12",
        "SETTLEMENT, " + MONTHLY_SUMMARIES + "?month=2026-12&tenantId=1",
        "SETTLEMENT, " + MONTHLY_RECORDS + "?month=2026-12&tenantId=0011&recordType=REFUND",
        "SETTLEMENT, " + MONTHLY_RECORDS + "?month=2026-12&tenantId=001",
        "SETTLEMENT, " + MONTHLY_RECORDS + "?month=2026-12&tenantId=001&recordType=PAYMENT",
        "SETTLEMENT, " + MONTHLY_RECORDS + "?month=2026-12&tenantId=001&recordType=REFUND&size=0",
        "SETTLEMENT, " + MONTHLY_RECORDS + "?month=2026-12&tenantId=001&recordType=REFUND&size=1001",
        "MILEAGE, " + DAILY_SUMMARIES + "?date=2026-12-18&tenantId=abc",
        "MILEAGE, " + DAILY_REFUNDS + "?date=2026-12-18",
        "MILEAGE, " + DAILY_REFUNDS + "?date=2026-12-18&tenantId=001&size=1001"
    })
    @DisplayName("API-PAY-11~14 지자체 번호, 받을 목록, 건수가 없거나 틀리면 거절한다")
    void rejectsInvalidInput(ServiceModule caller, String uri) throws Exception {
        rejected(send(caller, uri), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(getMonthlySummary, listMonthlyRecords, getDailyRefundSummary, listDailyRefunds);
    }

    @ParameterizedTest
    @ValueSource(strings = {MONTHLY_TENANTS, MONTHLY_SUMMARIES, MONTHLY_RECORDS, DAILY_SUMMARIES, DAILY_REFUNDS})
    @DisplayName("R-PAY-05 월 자료는 settlement, 하루 자료는 mileage만 부를 수 있다")
    void rejectsOtherCallers(String path) throws Exception {
        ServiceModule other = path.contains("monthly") ? ServiceModule.MILEAGE : ServiceModule.SETTLEMENT;
        String conditions = "?tenantId=001&month=2026-12&date=2026-12-18&recordType=REFUND";

        rejected(send(other, path + conditions), 403, "PAY_INTERNAL_FORBIDDEN");
        rejected(send(ServiceModule.BILLING, path + conditions), 403, "PAY_INTERNAL_FORBIDDEN");
        verifyNoInteractions(
                listMonthlyTenants, getMonthlySummary, listMonthlyRecords, getDailyRefundSummary, listDailyRefunds);
    }

    private static MonthlyRecordResult.MonthlyRecordResultBuilder record() {
        return MonthlyRecordResult.builder()
                .paymentId("P1")
                .paymentItemId("I1")
                .userId("U1")
                .tenantId("001")
                .itemType("PASS");
    }

    private ResultActions send(ServiceModule caller, String uri) throws Exception {
        return mvc.perform(get(uri).with(TrustedRequests.fromService(caller)));
    }

    private static void answers(ResultActions response, String json) throws Exception {
        response.andExpect(status().isOk()).andExpect(content().json(json, JsonCompareMode.STRICT));
    }

    private static void rejected(ResultActions response, int status, String code) throws Exception {
        response.andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code));
    }
}
