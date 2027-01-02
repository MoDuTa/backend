package com.moduta.billing.api.me;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
import com.moduta.billing.api.me.mapper.MePassApiMapperImpl;
import com.moduta.billing.application.pass.CheckPurchaseEligibility;
import com.moduta.billing.application.pass.GetPassGuide;
import com.moduta.billing.application.pass.ListMyPasses;
import com.moduta.billing.application.pass.PurchasePass;
import com.moduta.billing.application.pass.RefundPass;
import com.moduta.billing.application.pass.dto.ListMyPassesQuery;
import com.moduta.billing.application.pass.dto.MyPassCursor;
import com.moduta.billing.application.pass.dto.MyPassPosition;
import com.moduta.billing.application.pass.dto.MyPassResult;
import com.moduta.billing.application.pass.dto.MyPassScope;
import com.moduta.billing.application.pass.dto.PassGuideResult;
import com.moduta.billing.application.pass.dto.PurchaseEligibilityResult;
import com.moduta.billing.application.pass.dto.PurchasePassCommand;
import com.moduta.billing.application.pass.dto.PurchasePassResult;
import com.moduta.billing.application.pass.dto.RefundPassCommand;
import com.moduta.billing.application.pass.dto.RefundPassResult;
import com.moduta.billing.config.BillingConfig;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(MePassController.class)
@Import({BillingConfig.class, MePassApiMapperImpl.class})
class MePassControllerTest {

    private static final String ELIGIBILITY = "/me/billing/purchase-eligibility";
    private static final String ORDERS = "/me/billing/orders";
    private static final String PASSES = "/me/billing/passes";
    private static final String GUIDE = "/me/billing/pass-guide";
    private static final String KEY = "0193d4e7-1da0-7fa4-a501-f4c7b1632101";
    private static final String PURCHASE = """
            {"tenantId":"001","productId":"PASS_30D","confirmedChangeSeq":12}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CheckPurchaseEligibility checkPurchaseEligibility;

    @MockitoBean
    PurchasePass purchasePass;

    @MockitoBean
    ListMyPasses listMyPasses;

    @MockitoBean
    GetPassGuide getPassGuide;

    @MockitoBean
    RefundPass refundPass;

    @Test
    @DisplayName("API-BIL-01 구매 가능 여부와 조건을 명세의 필드로 답한다")
    void answersEligibility() throws Exception {
        when(checkPurchaseEligibility.execute("U1", "001", "PASS_30D"))
                .thenReturn(PurchaseEligibilityResult.builder()
                        .tenantId("001")
                        .productId("PASS_30D")
                        .isPurchasable(true)
                        .blockReasons(List.of())
                        .changeSeq(12L)
                        .productName("30일권")
                        .price(30_000)
                        .rideMinutes(60)
                        .validDays(30)
                        .refundWindowDays(7)
                        .partialRefund("NONE")
                        .build());

        mvc.perform(citizen(get(ELIGIBILITY).param("tenantId", "001").param("productId", "PASS_30D")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"tenantId":"001","productId":"PASS_30D","isPurchasable":true,"blockReasons":[],
                                 "changeSeq":12,"productName":"30일권","price":30000,"rideMinutes":60,"validDays":30,
                                 "refundWindowDays":7,"partialRefund":"NONE","unpaidTotal":null}}""", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-BIL-01 E1 살 수 없으면 200에 사유와 10진 문자열 합계를 담고, 사본에 없는 지자체면 503이다")
    void answersBlocked() throws Exception {
        when(checkPurchaseEligibility.execute("U1", "001", "PASS_30D"))
                .thenReturn(PurchaseEligibilityResult.builder()
                        .tenantId("001")
                        .productId("PASS_30D")
                        .isPurchasable(false)
                        .blockReasons(List.of("ARREARS"))
                        .unpaidTotal(4_000_001_500L)
                        .build());
        when(checkPurchaseEligibility.execute("U1", "002", "PASS_30D"))
                .thenThrow(new BusinessException(BillingErrorCode.BIL_TENANT_COPY_MISSING));

        mvc.perform(citizen(get(ELIGIBILITY).param("tenantId", "001").param("productId", "PASS_30D")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isPurchasable").value(false))
                .andExpect(jsonPath("$.data.blockReasons[0]").value("ARREARS"))
                .andExpect(jsonPath("$.data.unpaidTotal").value("4000001500"));
        rejected(
                get(ELIGIBILITY).param("tenantId", "002").param("productId", "PASS_30D"),
                503,
                "BIL_TENANT_COPY_MISSING");
    }

    @Test
    @DisplayName("API-BIL-01 지자체 번호나 상품 번호가 없거나 형식이 다르면 400이다")
    void rejectsInvalidEligibility() throws Exception {
        rejected(get(ELIGIBILITY).param("productId", "PASS_30D"), 400, "BIL_INVALID_INPUT");
        rejected(get(ELIGIBILITY).param("tenantId", "1").param("productId", "PASS_30D"), 400, "BIL_INVALID_INPUT");
        rejected(get(ELIGIBILITY).param("tenantId", "001"), 400, "BIL_INVALID_INPUT");
        rejected(
                get(ELIGIBILITY).param("tenantId", "001").param("productId", "P".repeat(41)), 400, "BIL_INVALID_INPUT");
        verifyNoInteractions(checkPurchaseEligibility);
    }

    @Test
    @DisplayName("API-BIL-02 주문을 만들었으면 201, 처음 주문을 다시 답하면 200이다")
    void purchases() throws Exception {
        PurchasePassResult.PurchasePassResultBuilder order = PurchasePassResult.builder()
                .result("ORDERED")
                .orderId("O1")
                .status("PENDING")
                .price(30_000)
                .paymentId("PAY-1")
                .isDelayGuided(false);
        when(purchasePass.execute(any()))
                .thenReturn(
                        order.isCreated(true).build(), order.isCreated(false).build());
        String body = """
                {"data":{"result":"ORDERED","orderId":"O1","status":"PENDING","price":30000,"paymentId":"PAY-1",
                         "isDelayGuided":false,"passId":null,"cancelReason":null,"changeSeq":null,"currentTerms":null}}""";

        mvc.perform(purchase(PURCHASE))
                .andExpect(status().isCreated())
                .andExpect(content().json(body, JsonCompareMode.STRICT));
        mvc.perform(purchase(PURCHASE))
                .andExpect(status().isOk())
                .andExpect(content().json(body, JsonCompareMode.STRICT));

        ArgumentCaptor<PurchasePassCommand> command = ArgumentCaptor.captor();
        verify(purchasePass, times(2)).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(PurchasePassCommand.builder()
                        .userId("U1")
                        .requestKey(KEY)
                        .tenantId("001")
                        .productId("PASS_30D")
                        .confirmedChangeSeq(12)
                        .build());
    }

    @Test
    @DisplayName("API-BIL-02·F-BIL-02 E1 조건이 바뀌었으면 200에 새 조건을 담는다")
    void answersChangedTerms() throws Exception {
        when(purchasePass.execute(any()))
                .thenReturn(PurchasePassResult.builder()
                        .result("TERMS_CHANGED")
                        .changeSeq(13L)
                        .currentTerms(PurchasePassResult.Terms.builder()
                                .price(35_000)
                                .rideMinutes(60)
                                .validDays(30)
                                .refundWindowDays(7)
                                .partialRefund("NONE")
                                .isOnSale(false)
                                .build())
                        .build());

        mvc.perform(purchase(PURCHASE))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"result":"TERMS_CHANGED","orderId":null,"status":null,"price":null,"paymentId":null,
                                 "isDelayGuided":null,"passId":null,"cancelReason":null,"changeSeq":13,
                                 "currentTerms":{"price":35000,"rideMinutes":60,"validDays":30,"refundWindowDays":7,
                                                 "partialRefund":"NONE","isOnSale":false}}}""", JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"productId\":\"PASS_30D\",\"confirmedChangeSeq\":12}",
                "{\"tenantId\":\"01\",\"productId\":\"PASS_30D\",\"confirmedChangeSeq\":12}",
                "{\"tenantId\":\"001\",\"productId\":\" \",\"confirmedChangeSeq\":12}",
                "{\"tenantId\":\"001\",\"productId\":\"PASS_30D\"}",
                "{\"tenantId\":\"001\",\"productId\":\"PASS_30D\",\"confirmedChangeSeq\":-1}"
            })
    @DisplayName("API-BIL-02 본문의 값이 없거나 형식이 다르면 400이다")
    void rejectsInvalidPurchase(String body) throws Exception {
        rejected(
                post(ORDERS)
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                400,
                "BIL_INVALID_INPUT");
        verifyNoInteractions(purchasePass);
    }

    @Test
    @DisplayName("API-BIL-02 요청 고유값이 없으면 400이고, 진행 중인 구매가 있으면 409다")
    void rejectsPurchase() throws Exception {
        mvc.perform(citizen(post(ORDERS).contentType(MediaType.APPLICATION_JSON).content(PURCHASE)))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(purchasePass);

        when(purchasePass.execute(any())).thenThrow(new BusinessException(BillingErrorCode.BIL_ORDER_PENDING));
        mvc.perform(purchase(PURCHASE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIL_ORDER_PENDING"));
    }

    @Test
    @DisplayName("API-BIL-03 이용권을 명세의 필드와 한국 시각으로 답하고, 커서로 다음 쪽을 잇는다")
    void lists() throws Exception {
        MyPassPosition position = new MyPassPosition(1, OffsetDateTime.parse("2026-12-19T01:00:05Z"), "P1");
        MyPassCursor next = new MyPassCursor(Instant.parse("2026-12-19T03:00:00.123456Z"), position);
        MyPassResult pass = MyPassResult.builder()
                .position(position)
                .entryType("PASS")
                .passId("P1")
                .tenantId("001")
                .tenantName("서울")
                .issueType("PURCHASE")
                .productName("30일권")
                .price(30_000)
                .rideMinutes(60)
                .validDays(30)
                .status("ISSUED")
                .displayStatus("UNUSED")
                .displayReasons(List.of())
                .issuedAt(OffsetDateTime.parse("2026-12-19T01:00:05Z"))
                .isRefundable(true)
                .expectedRefundAmount(30_000)
                .refundRule("FULL")
                .lastRefund(MyPassResult.LastRefund.builder()
                        .refundAttemptId("F1")
                        .status("FAILED")
                        .amount(30_000)
                        .refundRule("FULL")
                        .build())
                .build();
        when(listMyPasses.execute(any())).thenReturn(PageSlice.of(List.of(pass, pass), 1, row -> next));

        String body = mvc.perform(citizen(get(PASSES).param("scope", "HOLDING").param("size", "1")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"entryType":"PASS","passId":"P1","successionId":null,"tenantId":"001","tenantName":"서울",
                                  "issueType":"PURCHASE","productName":"30일권","price":30000,"rideMinutes":60,"validDays":30,
                                  "status":"ISSUED","displayStatus":"UNUSED","displayReasons":[],
                                  "issuedAt":"2026-12-19T10:00:05+09:00","startedAt":null,"expiresAt":null,
                                  "isRefundable":true,"expectedRefundAmount":30000,"refundRule":"FULL",
                                  "refundBlockReason":null,
                                  "lastRefund":{"refundAttemptId":"F1","status":"FAILED","amount":30000,"refundRule":"FULL",
                                                "cardCancelAmount":null,"mileageRestoreAmount":null}}],
                         "page":{"size":1}}""", JsonCompareMode.LENIENT))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = JsonPath.read(body, "$.page.nextCursor");
        mvc.perform(citizen(
                        get(PASSES).param("scope", "HOLDING").param("size", "1").param("cursor", cursor)))
                .andExpect(status().isOk());
        // 조건이 다른 목록의 커서는 받지 않는다
        mvc.perform(citizen(get(PASSES).param("scope", "PAST").param("cursor", cursor)))
                .andExpect(status().isBadRequest());
        // 첫 쪽을 조회한 시각이 빠진 커서도 받지 않는다
        String broken = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8)
                .replace("listedAt", "unknown");
        mvc.perform(citizen(get(PASSES)
                        .param("scope", "HOLDING")
                        .param(
                                "cursor",
                                Base64.getUrlEncoder().encodeToString(broken.getBytes(StandardCharsets.UTF_8)))))
                .andExpect(status().isBadRequest());

        ArgumentCaptor<ListMyPassesQuery> query = ArgumentCaptor.captor();
        verify(listMyPasses, times(2)).execute(query.capture());
        assertThat(query.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListMyPassesQuery.builder()
                        .userId("U1")
                        .scope(MyPassScope.HOLDING)
                        .after(next)
                        .size(1)
                        .build());
    }

    @Test
    @DisplayName("API-BIL-03 조건을 주지 않으면 전국의 전체를 20건씩 주고, 형식이 다르면 400이다")
    void listsByDefault() throws Exception {
        when(listMyPasses.execute(any())).thenReturn(new PageSlice<>(List.of(), null, 20));
        mvc.perform(citizen(get(PASSES)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[],"page":{"nextCursor":null,"size":20}}""", JsonCompareMode.STRICT));
        ArgumentCaptor<ListMyPassesQuery> query = ArgumentCaptor.captor();
        verify(listMyPasses).execute(query.capture());
        assertThat(query.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListMyPassesQuery.builder()
                        .userId("U1")
                        .scope(MyPassScope.ALL)
                        .size(20)
                        .build());

        rejected(get(PASSES).param("tenantId", "1"), 400, "BIL_INVALID_INPUT");
        rejected(get(PASSES).param("scope", "NONE"), 400, "BIL_INVALID_INPUT");
        rejected(get(PASSES).param("size", "0"), 400, "BIL_INVALID_INPUT");
        rejected(get(PASSES).param("size", "101"), 400, "BIL_INVALID_INPUT");
    }

    @Test
    @DisplayName("API-BIL-04 선택한 지자체의 안내를 명세의 필드로 답한다")
    void guides() throws Exception {
        when(getPassGuide.execute("U1", "001"))
                .thenReturn(PassGuideResult.builder()
                        .tenantId("001")
                        .canPurchase(false)
                        .canRide(true)
                        .blockReasons(List.of("PASS_OWNED"))
                        .passId("P1")
                        .displayStatus("VALID")
                        .expiresAt(OffsetDateTime.parse("2027-01-18T01:20:00Z"))
                        .build());

        mvc.perform(citizen(get(GUIDE).param("tenantId", "001")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"tenantId":"001","canPurchase":false,"canRide":true,"blockReasons":["PASS_OWNED"],
                                 "passId":"P1","displayStatus":"VALID","expiresAt":"2027-01-18T10:20:00+09:00",
                                 "pendingOrderId":null,"unpaidTotal":null}}""", JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-BIL-03 E1 지자체를 고르지 않았으면 선택하게 하고, 형식이 다르면 입력 오류로 답한다")
    void asksTenant() throws Exception {
        rejected(get(GUIDE), 400, "BIL_TENANT_REQUIRED");
        rejected(get(GUIDE).param("tenantId", ""), 400, "BIL_TENANT_REQUIRED");
        rejected(get(GUIDE).param("tenantId", "1"), 400, "BIL_INVALID_INPUT");
        verifyNoInteractions(getPassGuide);
    }

    @Test
    @DisplayName("API-BIL-05 환불을 접수했으면 201, 같은 요청의 기존 환불이면 200이고 시각은 한국 시각이다")
    void refunds() throws Exception {
        RefundPassResult.RefundPassResultBuilder refund = RefundPassResult.builder()
                .refundAttemptId("RF1")
                .passId("P1")
                .status("CHECKING")
                .amount(30_000)
                .refundRule("FULL")
                .requestedAt(OffsetDateTime.parse("2026-12-19T02:00:00Z"));
        when(refundPass.execute(any()))
                .thenReturn(
                        refund.isCreated(true).build(),
                        refund.isCreated(false)
                                .status("COMPLETED")
                                .cardCancelAmount(27_000)
                                .mileageRestoreAmount(3_000)
                                .build());

        mvc.perform(refund("P1").header("Idempotency-Key", KEY))
                .andExpect(status().isCreated())
                .andExpect(content().json("""
                        {"data":{"refundAttemptId":"RF1","passId":"P1","status":"CHECKING","amount":30000,
                                 "refundRule":"FULL","cardCancelAmount":null,"mileageRestoreAmount":null,
                                 "failReason":null,"requestedAt":"2026-12-19T11:00:00+09:00"}}""", JsonCompareMode.STRICT));
        mvc.perform(refund("P1").header("Idempotency-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"refundAttemptId":"RF1","passId":"P1","status":"COMPLETED","amount":30000,
                                 "refundRule":"FULL","cardCancelAmount":27000,"mileageRestoreAmount":3000,
                                 "failReason":null,"requestedAt":"2026-12-19T11:00:00+09:00"}}""", JsonCompareMode.STRICT));

        ArgumentCaptor<RefundPassCommand> command = ArgumentCaptor.captor();
        verify(refundPass, times(2)).execute(command.capture());
        assertThat(command.getValue())
                .usingRecursiveComparison()
                .isEqualTo(RefundPassCommand.builder()
                        .userId("U1")
                        .requestKey(KEY)
                        .passId("P1")
                        .build());
    }

    @Test
    @DisplayName("API-BIL-05·F-BIL-04 E2 payment가 받지 않은 환불도 201에 거절과 사유로 답한다")
    void answersRejectedRefund() throws Exception {
        when(refundPass.execute(any()))
                .thenReturn(RefundPassResult.builder()
                        .isCreated(true)
                        .refundAttemptId("RF1")
                        .passId("P1")
                        .status("REJECTED")
                        .amount(30_000)
                        .refundRule("FULL")
                        .failReason("PAY_REFUND_EXCEEDS_BALANCE")
                        .requestedAt(OffsetDateTime.parse("2026-12-19T02:00:00Z"))
                        .build());

        mvc.perform(refund("P1").header("Idempotency-Key", KEY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.failReason").value("PAY_REFUND_EXCEEDS_BALANCE"));
    }

    @ParameterizedTest
    @CsvSource({
        "BIL_PASS_NOT_FOUND, 404",
        "BIL_PASS_NOT_REFUNDABLE, 409",
        "BIL_SUCCESSION_PASS_NOT_REFUNDABLE, 409",
        "BIL_PASS_IN_USE, 409",
        "BIL_WITHDRAWAL_IN_PROGRESS, 409",
        "BIL_KEY_CONFLICT, 409"
    })
    @DisplayName("API-BIL-05·F-BIL-04 E1 환불할 수 없으면 명세의 상태 코드와 오류 코드로 답한다")
    void refusesRefund(BillingErrorCode code, int status) throws Exception {
        when(refundPass.execute(any())).thenThrow(new BusinessException(code));

        rejected(refund("P1").header("Idempotency-Key", KEY), status, code.name());
    }

    @Test
    @DisplayName("API-BIL-05 요청 고유값이 없거나 80자를 넘거나 이용권 번호가 40자를 넘으면 400이다")
    void rejectsInvalidRefund() throws Exception {
        mvc.perform(refund("P1")).andExpect(status().isBadRequest());
        mvc.perform(refund("P1").header("Idempotency-Key", "K".repeat(81))).andExpect(status().isBadRequest());
        rejected(refund("P".repeat(41)).header("Idempotency-Key", KEY), 400, "BIL_INVALID_INPUT");

        verifyNoInteractions(refundPass);
    }

    private static MockHttpServletRequestBuilder refund(String passId) {
        return citizen(post(PASSES + "/{passId}/refunds", passId));
    }

    private static MockHttpServletRequestBuilder citizen(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, "U1"));
    }

    private static MockHttpServletRequestBuilder purchase(String body) {
        return citizen(post(ORDERS)
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void rejected(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        mvc.perform(citizen(request))
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code));
    }
}
