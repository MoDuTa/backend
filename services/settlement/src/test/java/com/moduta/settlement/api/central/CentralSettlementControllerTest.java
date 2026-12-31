package com.moduta.settlement.api.central;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.settlement.api.central.mapper.CentralSettlementApiMapperImpl;
import com.moduta.settlement.application.monthly.GetMonthlySettlementSummary;
import com.moduta.settlement.application.monthly.ListMonthlySettlements;
import com.moduta.settlement.application.monthly.dto.GetMonthlySettlementSummaryCommand;
import com.moduta.settlement.application.monthly.dto.ListMonthlySettlementsCommand;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementResult;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult.ByStatus;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult.Total;
import com.moduta.settlement.config.SettlementConfig;
import com.moduta.settlement.domain.SettlementErrorCode;
import com.moduta.settlement.domain.monthly.HoldReason;
import com.moduta.settlement.domain.monthly.SettlementStatus;
import java.time.LocalDate;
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
import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(CentralSettlementController.class)
@Import({SettlementConfig.class, CentralSettlementApiMapperImpl.class})
class CentralSettlementControllerTest {

    private static final String LIST = "/central/settlement/monthly-settlements";
    private static final String SUMMARY = LIST + "/summary";
    private static final String RANGE = "?fromMonth=2026-11&toMonth=2026-11";
    private static final LocalDate NOVEMBER = LocalDate.of(2026, 11, 1);
    private static final String DETAIL = """
            {"differences":[{"field":"collectCardAmount","settlementValue":"2100","paymentValue":"2000"}],
             "items":[{"targetType":"COLLECTION","targetId":"ITEM-1","paymentItemId":"ITEM-1","amount":3000,
                       "occurredAt":"2026-11-20T10:05:00+09:00","kind":"VALUE_DIFFERENT"}],
             "isTruncated":false}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListMonthlySettlements listMonthlySettlements;

    @MockitoBean
    GetMonthlySettlementSummary getMonthlySettlementSummary;

    @Test
    @DisplayName("API-SET-02 명세의 필드로 답하고 보류 내용은 저장한 구조 그대로 준다")
    void listsMonths() throws Exception {
        MonthlySettlementResult closed = MonthlySettlementResult.builder()
                .tenantId("001")
                .settlementMonth(NOVEMBER)
                .status(SettlementStatus.CLOSED)
                .collectCount(1)
                .refundCount(1)
                .netCardAmount(1_400)
                .netMileageAmount(600)
                .settlementAmount(2_000)
                .closedAt(OffsetDateTime.parse("2026-11-30T17:00:41Z"))
                .build();
        MonthlySettlementResult held = MonthlySettlementResult.builder()
                .tenantId("002")
                .settlementMonth(NOVEMBER)
                .status(SettlementStatus.HOLD)
                .holdReason(HoldReason.MISMATCH)
                .holdStartedAt(OffsetDateTime.parse("2026-11-30T17:01:10Z"))
                .holdDetail(new JsonMapper().readTree(DETAIL))
                .collectCount(1)
                .netCardAmount(-2_100)
                .netMileageAmount(900)
                .settlementAmount(-1_200)
                .build();
        when(listMonthlySettlements.execute(any())).thenReturn(new PageSlice<>(List.of(closed, held), "다음", 50));

        send(LIST + RANGE)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[
                          {"tenantId":"001","settlementMonth":"2026-11","status":"CLOSED","holdReason":null,
                           "holdStartedAt":null,"holdDetail":null,"collectCount":1,"refundCount":1,
                           "netCardAmount":"1400","netMileageAmount":"600","settlementAmount":"2000",
                           "closedAt":"2026-12-01T02:00:41+09:00"},
                          {"tenantId":"002","settlementMonth":"2026-11","status":"HOLD","holdReason":"MISMATCH",
                           "holdStartedAt":"2026-12-01T02:01:10+09:00","holdDetail":%s,"collectCount":1,
                           "refundCount":0,"netCardAmount":"-2100","netMileageAmount":"900",
                           "settlementAmount":"-1200","closedAt":null}],
                         "page":{"nextCursor":"다음","size":50}}
                        """.formatted(DETAIL), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("API-SET-02·03 조건을 그대로 넘긴다")
    void passesConditions() throws Exception {
        when(listMonthlySettlements.execute(any())).thenReturn(new PageSlice<>(List.of(), null, 200));
        when(getMonthlySettlementSummary.execute(any())).thenReturn(emptySummary());

        send(LIST + RANGE + "&tenantId=002&status=HOLD&cursor=C1&size=200").andExpect(status().isOk());
        send(SUMMARY + RANGE + "&tenantId=002&status=HOLD").andExpect(status().isOk());

        ArgumentCaptor<ListMonthlySettlementsCommand> list =
                ArgumentCaptor.forClass(ListMonthlySettlementsCommand.class);
        verify(listMonthlySettlements).execute(list.capture());
        assertThat(list.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListMonthlySettlementsCommand.builder()
                        .fromMonth("2026-11")
                        .toMonth("2026-11")
                        .tenantId("002")
                        .status(SettlementStatus.HOLD)
                        .cursor("C1")
                        .size(200)
                        .build());
        ArgumentCaptor<GetMonthlySettlementSummaryCommand> summary =
                ArgumentCaptor.forClass(GetMonthlySettlementSummaryCommand.class);
        verify(getMonthlySettlementSummary).execute(summary.capture());
        assertThat(summary.getValue())
                .usingRecursiveComparison()
                .isEqualTo(GetMonthlySettlementSummaryCommand.builder()
                        .fromMonth("2026-11")
                        .toMonth("2026-11")
                        .tenantId("002")
                        .status(SettlementStatus.HOLD)
                        .build());
    }

    @Test
    @DisplayName("API-SET-03 거래가 없는 상태도 0건으로 넣어 세 상태의 합계와 총합을 명세의 필드로 답한다")
    void answersSummary() throws Exception {
        when(getMonthlySettlementSummary.execute(any()))
                .thenReturn(MonthlySettlementSummaryResult.builder()
                        .fromMonth(NOVEMBER)
                        .toMonth(NOVEMBER)
                        .byStatus(List.of(
                                ByStatus.builder().status(SettlementStatus.OPEN).build(),
                                ByStatus.builder().status(SettlementStatus.HOLD).build(),
                                ByStatus.builder()
                                        .status(SettlementStatus.CLOSED)
                                        .count(1)
                                        .netCardAmount(1_400)
                                        .netMileageAmount(600)
                                        .settlementAmount(2_000)
                                        .build()))
                        .total(Total.builder()
                                .count(1)
                                .netCardAmount(1_400)
                                .netMileageAmount(600)
                                .settlementAmount(2_000)
                                .build())
                        .build());

        send(SUMMARY + RANGE).andExpect(status().isOk()).andExpect(content().json("""
                        {"data":{"fromMonth":"2026-11","toMonth":"2026-11",
                                 "byStatus":[{"status":"OPEN","count":0,"netCardAmount":"0",
                                              "netMileageAmount":"0","settlementAmount":"0"},
                                             {"status":"HOLD","count":0,"netCardAmount":"0",
                                              "netMileageAmount":"0","settlementAmount":"0"},
                                             {"status":"CLOSED","count":1,"netCardAmount":"1400",
                                              "netMileageAmount":"600","settlementAmount":"2000"}],
                                 "total":{"count":1,"netCardAmount":"1400","netMileageAmount":"600",
                                          "settlementAmount":"2000"}}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {LIST, SUMMARY})
    @DisplayName("F-SET-02 E1 정산월이 빠진 요청은 조건 오류가 아니라 기간 오류로 답한다")
    void rejectsMissingRange(String path) throws Exception {
        BusinessException rejection = new BusinessException(SettlementErrorCode.SET_INVALID_MONTH_RANGE);
        when(listMonthlySettlements.execute(any())).thenThrow(rejection);
        when(getMonthlySettlementSummary.execute(any())).thenThrow(rejection);

        rejected(path, "SET_INVALID_MONTH_RANGE");
    }

    @ParameterizedTest
    @CsvSource({
        LIST + ", tenantId=1",
        LIST + ", tenantId=0011",
        LIST + ", status=DONE",
        LIST + ", size=0",
        LIST + ", size=201",
        LIST + ", size=a",
        SUMMARY + ", tenantId=abc",
        SUMMARY + ", status=DONE"
    })
    @DisplayName("F-SET-02 E1 허용하지 않는 조건과 범위 밖의 건수를 거절한다")
    void rejectsInvalidFilter(String path, String condition) throws Exception {
        rejected(path + RANGE + "&" + condition, "SET_INVALID_FILTER");
        verifyNoInteractions(listMonthlySettlements, getMonthlySettlementSummary);
    }

    private static MonthlySettlementSummaryResult emptySummary() {
        return MonthlySettlementSummaryResult.builder()
                .fromMonth(NOVEMBER)
                .toMonth(NOVEMBER)
                .byStatus(List.of())
                .total(Total.builder().build())
                .build();
    }

    private ResultActions send(String uri) throws Exception {
        return mvc.perform(get(uri).with(TrustedRequests.fromGateway().user(UserRole.CENTRAL_GENERAL, "A1")));
    }

    private void rejected(String uri, String code) throws Exception {
        send(uri)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(code));
    }
}
