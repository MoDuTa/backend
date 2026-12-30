package com.moduta.billing.api.me;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.moduta.billing.api.me.mapper.MeArrearsApiMapperImpl;
import com.moduta.billing.application.arrears.ListMyArrears;
import com.moduta.billing.application.arrears.PayArrears;
import com.moduta.billing.application.arrears.dto.ArrearsCursor;
import com.moduta.billing.application.arrears.dto.ArrearsPaymentResult;
import com.moduta.billing.application.arrears.dto.ArrearsResult;
import com.moduta.billing.application.arrears.dto.ArrearsScope;
import com.moduta.billing.application.arrears.dto.ListMyArrearsQuery;
import com.moduta.billing.application.arrears.dto.MyArrearsResult;
import com.moduta.billing.application.arrears.dto.PayArrearsCommand;
import com.moduta.billing.application.charge.FindRentalCharges;
import com.moduta.billing.application.charge.dto.ChargeStatus;
import com.moduta.billing.application.charge.dto.FindRentalChargesQuery;
import com.moduta.billing.application.charge.dto.RentalChargeResult;
import com.moduta.billing.config.BillingConfig;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(MeArrearsController.class)
@Import({BillingConfig.class, MeArrearsApiMapperImpl.class})
class MeArrearsControllerTest {

    private static final String ARREARS = "/me/billing/arrears";
    private static final String PAYMENTS = "/me/billing/arrears-payments";
    private static final String CHARGES = "/me/billing/rental-charge-queries";
    private static final String KEY = "0193d4e7-1da0-7fa4-a501-f4c7b1632103";
    private static final OffsetDateTime OCCURRED_AT = OffsetDateTime.parse("2026-12-18T10:30:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListMyArrears listMyArrears;

    @MockitoBean
    PayArrears payArrears;

    @MockitoBean
    FindRentalCharges findRentalCharges;

    @Test
    @DisplayName("API-BIL-06 합계는 문자열, 시각은 한국 시각으로 답하고 커서로 다음 쪽을 잇는다")
    void listsArrears() throws Exception {
        ArrearsResult arrears = ArrearsResult.builder()
                .arrearsId("A1")
                .rentalId("001-R1")
                .tenantId("001")
                .reason("RETURNED")
                .occurredAt(OCCURRED_AT)
                .amount(3_000)
                .status("UNPAID")
                .build();
        ArrearsCursor next = new ArrearsCursor("001", OCCURRED_AT, "A1");
        when(listMyArrears.execute(any()))
                .thenReturn(MyArrearsResult.builder()
                        .summary(MyArrearsResult.Summary.builder()
                                .unpaidTotal(3_000)
                                .unpaidCount(1)
                                .isRentalRestricted(true)
                                .byTenant(List.of(MyArrearsResult.TenantSummary.builder()
                                        .tenantId("001")
                                        .tenantName("서울")
                                        .unpaidTotal(3_000)
                                        .unpaidCount(1)
                                        .build()))
                                .build())
                        .page(PageSlice.of(List.of(arrears, arrears), 1, row -> next))
                        .build());

        String body = mvc.perform(citizen(get(ARREARS).param("size", "1")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"summary":{"unpaidTotal":"3000","unpaidCount":1,"isRentalRestricted":true,
                                            "byTenant":[{"tenantId":"001","tenantName":"서울","unpaidTotal":"3000",
                                                         "unpaidCount":1}]},
                                 "items":[{"arrearsId":"A1","rentalId":"001-R1","tenantId":"001","reason":"RETURNED",
                                           "occurredAt":"2026-12-18T19:30:00+09:00","amount":3000,"status":"UNPAID",
                                           "activeArrearsPaymentId":null,"paidAmount":null,"refundRequestedTotal":0,
                                           "refundedTotal":0}]},
                         "page":{"size":1}}""", JsonCompareMode.LENIENT))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(body, "$.page.nextCursor");
        mvc.perform(citizen(get(ARREARS).param("size", "1").param("cursor", cursor)))
                .andExpect(status().isOk());
        // 조건이 다른 목록의 커서는 받지 않는다
        rejected(get(ARREARS).param("status", "ALL").param("cursor", cursor));

        ArgumentCaptor<ListMyArrearsQuery> query = ArgumentCaptor.captor();
        verify(listMyArrears, times(2)).execute(query.capture());
        assertThat(query.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListMyArrearsQuery.builder()
                        .userId("U1")
                        .scope(ArrearsScope.UNPAID)
                        .after(next)
                        .size(1)
                        .build());
    }

    @Test
    @DisplayName("API-BIL-06 조건의 형식이 다르면 400이다")
    void rejectsQuery() throws Exception {
        rejected(get(ARREARS).param("tenantId", "1"));
        rejected(get(ARREARS).param("status", "PAID"));
        rejected(get(ARREARS).param("size", "0"));
        rejected(get(ARREARS).param("size", "101"));
        verifyNoInteractions(listMyArrears);
    }

    @Test
    @DisplayName("API-BIL-07 새 시도면 201, 기존 시도면 200으로 결제 번호와 건별 금액을 답한다")
    void pays() throws Exception {
        ArrearsPaymentResult.ArrearsPaymentResultBuilder result = ArrearsPaymentResult.builder()
                .arrearsPaymentId("Q1")
                .tenantId("001")
                .status("CHECKING")
                .totalAmount(3_000)
                .items(List.of(ArrearsPaymentResult.Item.builder()
                        .arrearsId("A1")
                        .amount(3_000)
                        .build()))
                .isDelayGuided(true);
        when(payArrears.execute(any()))
                .thenReturn(
                        result.isCreated(true).build(), result.isCreated(false).build());

        mvc.perform(pay("""
                        {"tenantId":"001","arrearsIds":["A1"]}"""))
                .andExpect(status().isCreated())
                .andExpect(content().json("""
                        {"data":{"arrearsPaymentId":"Q1","tenantId":"001","status":"CHECKING","totalAmount":3000,
                                 "items":[{"arrearsId":"A1","amount":3000}],"paymentId":null,"isDelayGuided":true,
                                 "endReason":null}}""", JsonCompareMode.STRICT));
        mvc.perform(pay("""
                        {"tenantId":"001"}""")).andExpect(status().isOk());

        ArgumentCaptor<PayArrearsCommand> commands = ArgumentCaptor.captor();
        verify(payArrears, times(2)).execute(commands.capture());
        assertThat(commands.getAllValues().getFirst())
                .usingRecursiveComparison()
                .isEqualTo(PayArrearsCommand.builder()
                        .userId("U1")
                        .requestKey(KEY)
                        .tenantId("001")
                        .arrearsIds(List.of("A1"))
                        .build());
        assertThat(commands.getAllValues().getLast().getArrearsIds()).isNull();
    }

    @Test
    @DisplayName("API-BIL-07 요청 고유값이 없거나 빈 목록, 겹친 번호, 100건이 넘는 목록이면 400이다")
    void rejectsPayment() throws Exception {
        String many = String.join(
                ",",
                IntStream.rangeClosed(1, 101)
                        .mapToObj(number -> "\"A" + number + "\"")
                        .toList());

        rejected(post(PAYMENTS).contentType(MediaType.APPLICATION_JSON).content("""
                {"tenantId":"001"}"""));
        for (String body : List.of(
                "{}",
                "{\"tenantId\":\"1\"}",
                "{\"tenantId\":\"001\",\"arrearsIds\":[]}",
                "{\"tenantId\":\"001\",\"arrearsIds\":[null]}",
                "{\"tenantId\":\"001\",\"arrearsIds\":[\"A1\",\"A1\"]}",
                "{\"tenantId\":\"001\",\"arrearsIds\":[" + many + "]}")) {
            mvc.perform(pay(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(payArrears);
    }

    @Test
    @DisplayName("F-BIL-06 E1·E2 낼 수 없는 미납과 결제 중인 미납을 명세의 코드로 답한다")
    void answersPaymentErrors() throws Exception {
        for (BillingErrorCode code : List.of(
                BillingErrorCode.BIL_ARREARS_INVALID_TARGET, BillingErrorCode.BIL_ARREARS_PAYMENT_IN_PROGRESS)) {
            doThrow(new BusinessException(code)).when(payArrears).execute(any());

            mvc.perform(pay("""
                            {"tenantId":"001"}"""))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value(code.name()));
        }
    }

    @Test
    @DisplayName("API-BIL-08 본인 대여의 청구 상태를 회원 번호 없이 답한다")
    void findsCharges() throws Exception {
        when(findRentalCharges.execute(any()))
                .thenReturn(List.of(RentalChargeResult.builder()
                        .rentalId("001-R1")
                        .userId("U1")
                        .chargeStatus(ChargeStatus.UNPAID)
                        .amount(3_000)
                        .arrearsId("A1")
                        .build()));

        mvc.perform(citizen(
                        post(CHARGES).contentType(MediaType.APPLICATION_JSON).content("""
                        {"rentalIds":["001-R1","001-R2"]}""")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"rentalId":"001-R1","chargeStatus":"UNPAID","amount":3000,"arrearsId":"A1",
                                  "refundRequestedTotal":0,"refundedTotal":0}]}""", JsonCompareMode.STRICT));

        ArgumentCaptor<FindRentalChargesQuery> query = ArgumentCaptor.captor();
        verify(findRentalCharges).execute(query.capture());
        assertThat(query.getValue())
                .usingRecursiveComparison()
                .isEqualTo(FindRentalChargesQuery.ofUser("U1", List.of("001-R1", "001-R2")));
    }

    @Test
    @DisplayName("API-BIL-08 대여 번호가 없거나 100건을 넘거나 40자를 넘으면 400이다")
    void rejectsCharges() throws Exception {
        for (String body : List.of(
                "{}",
                "{\"rentalIds\":null}",
                "{\"rentalIds\":[]}",
                "{\"rentalIds\":[\"" + "1".repeat(41) + "\"]}",
                "{\"rentalIds\":[" + String.join(",", Collections.nCopies(101, "\"001-R1\"")) + "]}")) {
            rejected(post(CHARGES).contentType(MediaType.APPLICATION_JSON).content(body));
        }
        verifyNoInteractions(findRentalCharges);
    }

    private static MockHttpServletRequestBuilder citizen(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, "U1"));
    }

    private static MockHttpServletRequestBuilder pay(String body) {
        return citizen(post(PAYMENTS)
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void rejected(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(citizen(request)).andExpect(status().isBadRequest());
    }
}
