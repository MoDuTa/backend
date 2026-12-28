package com.moduta.payment.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.payment.api.internal.mapper.InternalPaymentApiMapperImpl;
import com.moduta.payment.application.payment.CreatePayment;
import com.moduta.payment.application.payment.ListPaymentStatuses;
import com.moduta.payment.application.payment.dto.CreatePaymentCommand;
import com.moduta.payment.application.payment.dto.CreatePaymentResult;
import com.moduta.payment.application.payment.dto.PaymentResult;
import com.moduta.payment.application.payment.dto.PaymentStatusResult;
import com.moduta.payment.config.PaymentConfig;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.domain.payment.SourceType;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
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

@WebMvcTest(InternalPaymentController.class)
@Import({PaymentConfig.class, InternalPaymentApiMapperImpl.class})
class InternalPaymentControllerTest {

    private static final String PAYMENTS = "/internal/payment/payments";
    private static final String STATUS_QUERIES = "/internal/payment/payment-status-queries";
    private static final String SOURCE_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632010";
    private static final String USER_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632005";
    private static final String ITEM_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private static final String ITEM_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632012";
    private static final String PAYMENT_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632013";

    /** API 명세서 3.1의 요청 예시 */
    private static final String CREATE = """
            {"sourceType":"ARREARS_PAYMENT","sourceId":"%s","userId":"%s","tenantId":"001","items":[\
            {"itemType":"ARREARS","sourceItemId":"%s","amount":3000},\
            {"itemType":"ARREARS","sourceItemId":"%s","amount":1000}]}""".formatted(SOURCE_ID, USER_ID, ITEM_1, ITEM_2);

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CreatePayment createPayment;

    @MockitoBean
    ListPaymentStatuses listPaymentStatuses;

    @Test
    @DisplayName("API-PAY-07 새로 만들면 201과 명세의 필드로 답한다. 나누기 전의 금액은 null이다")
    void creates() throws Exception {
        when(createPayment.execute(any()))
                .thenReturn(CreatePaymentResult.created(payment("PENDING", null, null, null, null)));

        mvc.perform(fromBilling(create(CREATE)))
                .andExpect(status().isCreated())
                .andExpect(
                        content().json("""
                        {"data":{"paymentId":"%s","sourceType":"ARREARS_PAYMENT","sourceId":"%s","userId":"%s","tenantId":"001",
                                 "status":"PENDING","expiresAt":"2026-12-19T10:03:00+09:00","closedAt":null,
                                 "items":[{"paymentItemId":"I1","itemType":"ARREARS","sourceItemId":"%s","amount":3000,
                                           "cardAmount":null,"mileageAmount":null}],
                                 "mileageLastSeq":null}}
                        """.formatted(PAYMENT_ID, SOURCE_ID, USER_ID, ITEM_1), JsonCompareMode.STRICT));

        ArgumentCaptor<CreatePaymentCommand> command = ArgumentCaptor.forClass(CreatePaymentCommand.class);
        verify(createPayment).execute(command.capture());
        assertThat(command.getValue().getSourceType()).isEqualTo(SourceType.ARREARS_PAYMENT);
        assertThat(command.getValue().getSourceId()).isEqualTo(SOURCE_ID);
        assertThat(command.getValue().getUserId()).isEqualTo(USER_ID);
        assertThat(command.getValue().getTenantId()).isEqualTo("001");
        assertThat(command.getValue().getItems())
                .extracting(
                        CreatePaymentCommand.Item::getItemType,
                        CreatePaymentCommand.Item::getSourceItemId,
                        CreatePaymentCommand.Item::getAmount)
                .containsExactly(tuple(ItemType.ARREARS, ITEM_1, 3000), tuple(ItemType.ARREARS, ITEM_2, 1000));
    }

    @Test
    @DisplayName("API-PAY-07 기존 결제면 200으로 답하고, 끝났으면 종료 시각과 나눈 금액, 마지막 차수를 담는다")
    void answersExisting() throws Exception {
        when(createPayment.execute(any()))
                .thenReturn(CreatePaymentResult.existing(
                        payment("SUCCEEDED", OffsetDateTime.parse("2026-12-19T01:01:12Z"), 2250, 750, 2L)));

        mvc.perform(fromBilling(create(CREATE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.closedAt").value("2026-12-19T10:01:12+09:00"))
                .andExpect(jsonPath("$.data.items[0].cardAmount").value(2250))
                .andExpect(jsonPath("$.data.items[0].mileageAmount").value(750))
                .andExpect(jsonPath("$.data.mileageLastSeq").value(2));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"sourceType\":\"ARREARS_PAYMENT\"|\"sourceType\":null",
                "\"sourceType\":\"ARREARS_PAYMENT\"|\"sourceType\":\"RENTAL\"",
                "\"sourceType\":\"ARREARS_PAYMENT\"|\"sourceType\":1",
                "\"sourceId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632010\"|\"sourceId\":\"S1\"",
                "\"sourceId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632010\"|\"sourceId\":null",
                "\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632005\"|\"userId\":\" \"",
                "\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632005\"|\"userId\":7",
                "\"userId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632005\"|\"userId\":\"01234567890123456789012345678901234567890\"",
                "\"tenantId\":\"001\"|\"tenantId\":\"1\"",
                "\"tenantId\":\"001\"|\"tenantId\":null",
                "\"itemType\":\"ARREARS\"|\"itemType\":\"FEE\"",
                "\"itemType\":\"ARREARS\"|\"itemType\":null",
                "\"sourceItemId\":\"0193d4e7-1da0-7fa4-a501-f4c7b1632011\"|\"sourceItemId\":\"A1\"",
                "\"amount\":3000|\"amount\":null",
                "\"amount\":3000|\"amount\":3000.5",
                "\"amount\":3000|\"amount\":\"3000\""
            })
    @DisplayName("API-PAY-07 필수값이 없거나 형식이 틀리면 400")
    void rejectsInvalidCreate(String valid, String invalid) throws Exception {
        assertThat(CREATE).contains(valid);
        rejected(fromBilling(create(CREATE.replace(valid, invalid))), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(createPayment);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "null", "[null]"})
    @DisplayName("API-PAY-07 항목이 없거나 비어 있으면 400")
    void rejectsNoItems(String items) throws Exception {
        String body = CREATE.substring(0, CREATE.indexOf('[')) + items + "}";
        rejected(fromBilling(create(body)), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(createPayment);
    }

    @ParameterizedTest
    @CsvSource({"PAY_AMOUNT_NOT_POSITIVE,400", "PAY_SOURCE_CONFLICT,409"})
    @DisplayName("F-PAY-05 E1·E2 거절 사유마다 명세의 상태 코드로 답한다")
    void answersRejection(PaymentErrorCode code, int status) throws Exception {
        when(createPayment.execute(any())).thenThrow(new BusinessException(code));

        rejected(fromBilling(create(CREATE)), status, code.name());
    }

    @Test
    @DisplayName("API-PAY-09 번호마다 명세의 필드로 답하고 없는 번호는 isFound만 false로 답한다")
    void listsStatuses() throws Exception {
        when(listPaymentStatuses.execute(List.of(PAYMENT_ID, "N1")))
                .thenReturn(List.of(
                        PaymentStatusResult.builder()
                                .paymentId(PAYMENT_ID)
                                .isFound(true)
                                .status("SUCCEEDED")
                                .closedAt(OffsetDateTime.parse("2026-12-01T01:01:12Z"))
                                .mileageLastSeq(2L)
                                .build(),
                        PaymentStatusResult.builder().paymentId("N1").build()));

        mvc.perform(fromMileage(query("{\"paymentIds\":[\"%s\",\"N1\"]}".formatted(PAYMENT_ID))))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":[{"paymentId":"%s","isFound":true,"status":"SUCCEEDED","closedAt":"2026-12-01T10:01:12+09:00",
                                  "mileageLastSeq":2},
                                 {"paymentId":"N1","isFound":false,"status":null,"closedAt":null,"mileageLastSeq":null}]}
                        """.formatted(PAYMENT_ID), JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"paymentIds\":null}",
                "{\"paymentIds\":[]}",
                "{\"paymentIds\":[null]}",
                "{\"paymentIds\":[\" \"]}",
                "{\"paymentIds\":[1]}",
                "{\"paymentIds\":[\"01234567890123456789012345678901234567890\"]}"
            })
    @DisplayName("API-PAY-09 목록이 비었거나 번호의 형식이 틀리면 400")
    void rejectsInvalidQuery(String body) throws Exception {
        rejected(fromMileage(query(body)), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(listPaymentStatuses);
    }

    @Test
    @DisplayName("API-PAY-09 100건을 넘으면 400과 명세의 코드로 답한다")
    void rejectsTooMany() throws Exception {
        when(listPaymentStatuses.execute(any())).thenThrow(new BusinessException(PaymentErrorCode.PAY_TOO_MANY_IDS));

        rejected(fromMileage(query("{\"paymentIds\":[\"N1\"]}")), 400, "PAY_TOO_MANY_IDS");
    }

    @ParameterizedTest
    @EnumSource(
            value = ServiceModule.class,
            names = {"GATEWAY", "MILEAGE", "SETTLEMENT"})
    @DisplayName("API-PAY-07 billing이 아닌 호출자는 403")
    void rejectsOtherCreators(ServiceModule caller) throws Exception {
        rejected(create(CREATE).with(TrustedRequests.fromService(caller)), 403, "PAY_INTERNAL_FORBIDDEN");
        verifyNoInteractions(createPayment);
    }

    @ParameterizedTest
    @EnumSource(
            value = ServiceModule.class,
            names = {"GATEWAY", "BILLING", "SETTLEMENT"})
    @DisplayName("API-PAY-09 mileage가 아닌 호출자는 403")
    void rejectsOtherReaders(ServiceModule caller) throws Exception {
        rejected(
                query("{\"paymentIds\":[\"N1\"]}").with(TrustedRequests.fromService(caller)),
                403,
                "PAY_INTERNAL_FORBIDDEN");
        verifyNoInteractions(listPaymentStatuses);
    }

    @Test
    @DisplayName("API-PAY-07·09 내부 토큰이 없으면 401")
    void rejectsNoToken() throws Exception {
        rejected(create(CREATE), 401, "PAY_INTERNAL_AUTH_REQUIRED");
        rejected(query("{\"paymentIds\":[\"N1\"]}"), 401, "PAY_INTERNAL_AUTH_REQUIRED");
    }

    private static PaymentResult payment(
            String status,
            @Nullable OffsetDateTime closedAt,
            @Nullable Integer cardAmount,
            @Nullable Integer mileageAmount,
            @Nullable Long mileageLastSeq) {
        return PaymentResult.builder()
                .paymentId(PAYMENT_ID)
                .sourceType("ARREARS_PAYMENT")
                .sourceId(SOURCE_ID)
                .userId(USER_ID)
                .tenantId("001")
                .status(status)
                .expiresAt(OffsetDateTime.parse("2026-12-19T01:03:00Z"))
                .closedAt(closedAt)
                .items(List.of(PaymentResult.Item.builder()
                        .paymentItemId("I1")
                        .itemType("ARREARS")
                        .sourceItemId(ITEM_1)
                        .amount(3000)
                        .cardAmount(cardAmount)
                        .mileageAmount(mileageAmount)
                        .build()))
                .mileageLastSeq(mileageLastSeq)
                .build();
    }

    private static MockHttpServletRequestBuilder create(String body) {
        return post(PAYMENTS).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder query(String body) {
        return post(STATUS_QUERIES).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder fromBilling(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromService(ServiceModule.BILLING));
    }

    private static MockHttpServletRequestBuilder fromMileage(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromService(ServiceModule.MILEAGE));
    }

    private void rejected(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        mvc.perform(request)
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code));
    }
}
