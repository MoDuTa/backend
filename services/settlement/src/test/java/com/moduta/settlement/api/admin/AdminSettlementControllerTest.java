package com.moduta.settlement.api.admin;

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
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.settlement.api.admin.mapper.AdminSettlementApiMapperImpl;
import com.moduta.settlement.application.monthly.ListTenantMonthlySettlements;
import com.moduta.settlement.application.monthly.dto.ItemTotalResult;
import com.moduta.settlement.application.monthly.dto.ListTenantMonthlySettlementsCommand;
import com.moduta.settlement.application.monthly.dto.TenantMonthlySettlementResult;
import com.moduta.settlement.config.SettlementConfig;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.SettlementErrorCode;
import com.moduta.settlement.domain.monthly.SettlementStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(AdminSettlementController.class)
@Import({SettlementConfig.class, AdminSettlementApiMapperImpl.class})
class AdminSettlementControllerTest {

    private static final String PATH = "/admin/settlement/monthly-settlements";
    private static final String RANGE = "?fromMonth=2026-10&toMonth=2026-11";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListTenantMonthlySettlements listTenantMonthlySettlements;

    @Test
    @DisplayName("API-SET-01 명세의 필드로 답하고 합계는 문자열, 시각은 한국 시간대로 준다")
    void answersMonths() throws Exception {
        when(listTenantMonthlySettlements.execute(any())).thenReturn(List.of(emptyMonth(), closedMonth()));

        send(PATH + RANGE).andExpect(status().isOk()).andExpect(content().json("""
                        {"data":[
                          {"tenantId":"001","settlementMonth":"2026-10","hasTransactions":false,"status":null,
                           "collectCount":0,"collectAmount":"0","collectCardAmount":"0","collectMileageAmount":"0",
                           "refundCount":0,"refundAmount":"0","refundCardAmount":"0","refundMileageAmount":"0",
                           "netCardAmount":"0","netMileageAmount":"0","settlementAmount":"0","closedAt":null,
                           "itemTotals":[]},
                          {"tenantId":"001","settlementMonth":"2026-11","hasTransactions":true,"status":"CLOSED",
                           "collectCount":1,"collectAmount":"3000","collectCardAmount":"2100",
                           "collectMileageAmount":"900","refundCount":1,"refundAmount":"1000",
                           "refundCardAmount":"700","refundMileageAmount":"300","netCardAmount":"1400",
                           "netMileageAmount":"600","settlementAmount":"2000",
                           "closedAt":"2026-12-01T02:00:41+09:00",
                           "itemTotals":[
                             {"itemType":"PASS","collectCount":1,"collectAmount":"3000","collectCardAmount":"2100",
                              "collectMileageAmount":"900","refundCount":1,"refundAmount":"1000",
                              "refundCardAmount":"700","refundMileageAmount":"300"}]}]}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-SET-01 1단계 요청에 다른 지자체 번호를 넣어도 관리자의 소속 지자체만 조회한다")
    void usesOwnTenant() throws Exception {
        when(listTenantMonthlySettlements.execute(any())).thenReturn(List.of());

        send(PATH + RANGE + "&tenantId=002").andExpect(status().isOk());

        ArgumentCaptor<ListTenantMonthlySettlementsCommand> command =
                ArgumentCaptor.forClass(ListTenantMonthlySettlementsCommand.class);
        verify(listTenantMonthlySettlements).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListTenantMonthlySettlementsCommand.builder()
                        .tenantId("001")
                        .fromMonth("2026-10")
                        .toMonth("2026-11")
                        .build());
    }

    @Test
    @DisplayName("F-SET-01 E1 정산월이 빠지거나 틀리면 기간 오류로 답한다")
    void rejectsInvalidRange() throws Exception {
        when(listTenantMonthlySettlements.execute(any()))
                .thenThrow(new BusinessException(SettlementErrorCode.SET_INVALID_MONTH_RANGE));

        send(PATH)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SET_INVALID_MONTH_RANGE"))
                .andExpect(jsonPath("$.message").value("조회 기간은 12개월 이내로 선택해 주세요."));
    }

    @Test
    @DisplayName("F-SET-01 E1 소속 지자체가 없는 요청은 거절한다")
    void rejectsWithoutTenant() throws Exception {
        mvc.perform(get(PATH + RANGE).with(TrustedRequests.fromGateway().user(UserRole.TENANT_MASTER, "A1")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SET_FORBIDDEN"));
        verifyNoInteractions(listTenantMonthlySettlements);
    }

    private static TenantMonthlySettlementResult emptyMonth() {
        return TenantMonthlySettlementResult.builder()
                .tenantId("001")
                .settlementMonth(LocalDate.of(2026, 10, 1))
                .itemTotals(List.of())
                .build();
    }

    private static TenantMonthlySettlementResult closedMonth() {
        return TenantMonthlySettlementResult.builder()
                .tenantId("001")
                .settlementMonth(LocalDate.of(2026, 11, 1))
                .hasTransactions(true)
                .status(SettlementStatus.CLOSED)
                .collectCount(1)
                .collectAmount(3_000)
                .collectCardAmount(2_100)
                .collectMileageAmount(900)
                .refundCount(1)
                .refundAmount(1_000)
                .refundCardAmount(700)
                .refundMileageAmount(300)
                .netCardAmount(1_400)
                .netMileageAmount(600)
                .settlementAmount(2_000)
                .closedAt(OffsetDateTime.parse("2026-11-30T17:00:41Z"))
                .itemTotals(List.of(ItemTotalResult.builder()
                        .itemType(ItemType.PASS)
                        .collectCount(1)
                        .collectAmount(3_000)
                        .collectCardAmount(2_100)
                        .collectMileageAmount(900)
                        .refundCount(1)
                        .refundAmount(1_000)
                        .refundCardAmount(700)
                        .refundMileageAmount(300)
                        .build()))
                .build();
    }

    private ResultActions send(String uri) throws Exception {
        return mvc.perform(get(uri).with(TrustedRequests.fromGateway()
                .user(UserRole.TENANT_GENERAL, "A1")
                .userTenant(TestNumbers.SEOUL)));
    }
}
